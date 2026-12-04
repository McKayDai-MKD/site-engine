package com.mckay.engine.datasource;

/**
 * MakeRandom 边界规格（tech.make-random 内嵌属性）：totalSymbol 为下限基准，diffNumber 为范围偏移。
 *
 * 语义（DataSourceExecutor.randomValue，因 旧版无权威文档，采用合理有界随机并测试固化）：
 * 结果 = totalSymbol + random(0..diffNumber)，即落在 [totalSymbol, totalSymbol+diffNumber]。
 * totalSymbol 缺省 → 默认 [0,100]（现有行为）；diffNumber 缺省 0 → 常值 totalSymbol。
 */
public record MakeRandomSpec(Integer totalSymbol, Integer diffNumber) {}