package com.mckay.engine.render;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LiquidProcessorTest {
    private final LiquidProcessor processor = new LiquidProcessor();

    @Test void rendersSimpleVariable() {
        assertEquals("Hello World", processor.render("Hello {{ name }}", Map.of("name", "World")));
    }

    @Test void rendersLoop() {
        assertEquals("123",
            processor.render("{% for i in items %}{{ i }}{% endfor %}", Map.of("items", List.of(1, 2, 3))));
    }

    @Test void rendersConditional() {
        assertEquals("yes", processor.render("{% if show %}yes{% else %}no{% endif %}", Map.of("show", true)));
    }

    @Test void rendersNullContextAsEmpty() {
        assertEquals("", processor.render("{% for i in missing %}{{ i }}{% endfor %}", Map.of()));
    }

    @Test void tFilterResolvesTranslationFromTranslationsVariable() {
        // {{ 'greeting' | t }} 从顶层 translations map 查 key。
        String out = processor.render("{{ 'greeting' | t }}", Map.of("translations", Map.of("greeting", "Hello")));
        assertEquals("Hello", out);
    }

    @Test void tFilterReturnsKeyWhenTranslationMissingOrNoTranslations() {
        assertEquals("unknown", processor.render("{{ 'unknown' | t }}",
            Map.of("translations", Map.of("greeting", "Hello"))), "未翻译 key → 原样返回");
        assertEquals("greeting", processor.render("{{ 'greeting' | t }}", Map.of()),
            "无 translations 变量 → 原样返回 key（additive 不变更）");
    }

    @Test void tFilterIgnoresNonMapTranslations() {
        String out = processor.render("{{ 'greeting' | t }}", Map.of("translations", "not-a-map"));
        assertTrue(out.contains("greeting"), "translations 非 map → 不翻译");
    }

    @Test void rendersRepeatedlyWithDifferentContexts() {
        String tpl = "Hi {{ name }}";
        assertEquals("Hi A", processor.render(tpl, Map.of("name", "A")));
        assertEquals("Hi B", processor.render(tpl, Map.of("name", "B")));
    }

    @Test void rendersConcurrentlyWithoutCrossThreadCorruption() throws Exception {
        // liqp Template.render() 每次调用写共享字段 this.templateContext（非 final 实例字段），
        // 跨线程共享同一 Template 并发 render 是数据竞争。此测试用"每线程 distinct items"放大
        // 竞争窗口：若线程读到别的线程的 templateContext，输出会混入别的线程 id，从而被断言捕获。
        String tpl = "{% for i in items %}{{ i }}-{% endfor %}";
        int threads = 8;
        int perThread = 2000;
        int itemsPerThread = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger corruptions = new AtomicInteger();
        Future<?>[] futures = new Future<?>[threads];
        for (int t = 0; t < threads; t++) {
            final int id = t;
            List<Integer> items = IntStream.range(0, itemsPerThread).map(i -> id).boxed().collect(Collectors.toList());
            String expected = IntStream.range(0, itemsPerThread)
                .mapToObj(i -> id + "-").collect(Collectors.joining());
            futures[t] = pool.submit(() -> {
                start.await();
                for (int i = 0; i < perThread; i++) {
                    String out = processor.render(tpl, Map.of("items", items));
                    if (!expected.equals(out)) corruptions.incrementAndGet();
                }
                return null;
            });
        }
        start.countDown();
        for (Future<?> f : futures) f.get(60, TimeUnit.SECONDS);
        pool.shutdownNow();
        assertEquals(0, corruptions.get(), "cross-thread context corruption detected (shared cache is not thread-safe)");
    }
}
