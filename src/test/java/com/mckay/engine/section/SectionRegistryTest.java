package com.mckay.engine.section;

import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class SectionRegistryTest {
    private final SectionRegistry registry = new SectionRegistry(Map.of(
        "page", Section.TEMPLATE,
        "ui-component", Section.TEMPLATE,
        "product", Section.BUSINESS,
        "custom-form", Section.BUSINESS,
        "site-config", Section.SYSTEM,
        "translate-config", Section.SYSTEM,
        "customer-lead", Section.FEEDBACK,
        "form-submission", Section.FEEDBACK));

    @Test void resolvesSection() {
        assertEquals(Section.TEMPLATE, registry.sectionOf("page"));
        assertEquals(Section.BUSINESS, registry.sectionOf("product"));
        assertEquals(Section.SYSTEM, registry.sectionOf("site-config"));
        assertEquals(Section.FEEDBACK, registry.sectionOf("customer-lead"));
    }

    @Test void isChecksMembership() {
        assertTrue(registry.is("product", Section.BUSINESS));
        assertFalse(registry.is("page", Section.BUSINESS));
    }

    @Test void unknownCollectionThrows() {
        assertThrows(IllegalArgumentException.class, () -> registry.sectionOf("ghost"));
    }

    @Test void sectionEnumHasFourValues() {
        assertEquals(4, Section.values().length);
    }

    @Test void supplierConstructorResolvesDynamically() {
        // F4: Supplier 委托构造器 —— 每次 sectionOf 从 supplier 现取（EngineBeans 用 SectionRegistryService::current）。
        java.util.concurrent.atomic.AtomicReference<Map<String, Section>> ref =
            new java.util.concurrent.atomic.AtomicReference<>(Map.of("page", Section.TEMPLATE));
        SectionRegistry dyn = new SectionRegistry(ref::get);
        assertEquals(Section.TEMPLATE, dyn.sectionOf("page"));
        assertTrue(dyn.is("page", Section.TEMPLATE));
        // 换底层映射 → 同实例反映新值（动态委托）
        ref.set(Map.of("page", Section.BUSINESS));
        assertEquals(Section.BUSINESS, dyn.sectionOf("page"));
        assertThrows(IllegalArgumentException.class, () -> dyn.sectionOf("ghost"));
    }
}
