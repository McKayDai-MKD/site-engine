package com.mckay.engine.datasource;
import java.util.Map;
import java.util.Set;

/** collectionName(单数 content-type id) → Strapi plural API 路径（如 "product" → "products"）。 */
public class CollectionRegistry {
    private final Map<String, String> pluralPaths;
    /** 参与站点隔离（共享 Strapi 场景）的集合：查询编译时注入 site 过滤。交付模式（每站自己的 Strapi）为空。 */
    private final Set<String> siteScoped;

    public CollectionRegistry(Map<String, String> pluralPaths) {
        this(pluralPaths, Set.of());
    }

    public CollectionRegistry(Map<String, String> pluralPaths, Set<String> siteScoped) {
        this.pluralPaths = Map.copyOf(pluralPaths);
        this.siteScoped = Set.copyOf(siteScoped);
    }

    public String pluralPath(String collectionName) {
        String p = pluralPaths.get(collectionName);
        if (p == null) throw new IllegalArgumentException("Unknown collection: " + collectionName);
        return p;
    }

    public boolean contains(String collectionName) {
        return pluralPaths.containsKey(collectionName);
    }

    /** 该集合是否按 site 隔离（共享 Strapi 场景才有 site 属性；交付模式无）。 */
    public boolean isSiteScoped(String collectionName) {
        return siteScoped.contains(collectionName);
    }

    /** 反查：plural API 路径 → 单数 collectionName。查不到抛 IllegalArgumentException。 */
    public String singularName(String pluralPath) {
        for (Map.Entry<String, String> e : pluralPaths.entrySet()) {
            if (e.getValue().equals(pluralPath)) return e.getKey();
        }
        throw new IllegalArgumentException("Unknown plural path: " + pluralPath);
    }
}
