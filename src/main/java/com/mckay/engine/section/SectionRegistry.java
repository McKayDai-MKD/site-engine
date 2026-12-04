package com.mckay.engine.section;
import java.util.Map;
import java.util.function.Supplier;

/** collectionName(单数 content-type id) → Section（§5 四段分层）。 */
public class SectionRegistry {
    private final Map<String, Section> sections;   // 不可变模式：构造时固定
    private final Supplier<Map<String, Section>> supplier; // 动态模式：每次现取（F4 委托 SectionRegistryService）

    public SectionRegistry(Map<String, Section> sections) {
        this.sections = Map.copyOf(sections);
        this.supplier = null;
    }

    /** 动态委托：sectionOf 每次从 supplier 现取（EngineBeans 用 SectionRegistryService::current）。 */
    public SectionRegistry(Supplier<Map<String, Section>> supplier) {
        this.sections = null;
        this.supplier = supplier;
    }

    public Section sectionOf(String collectionName) {
        Section s = (supplier != null ? supplier.get() : sections).get(collectionName);
        if (s == null) throw new IllegalArgumentException("Unknown collection: " + collectionName);
        return s;
    }

    public boolean is(String collectionName, Section section) {
        return sectionOf(collectionName) == section;
    }
}
