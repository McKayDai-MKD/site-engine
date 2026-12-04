package com.mckay.engine.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.model.SiteConfiguration;
import jakarta.inject.Singleton;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Singleton
public class PlanService {
    private final SiteConfigService siteConfigService;
    private final StrapiClient client;
    private final CacheService cache;
    private final ObjectMapper mapper;

    public record Entitlement(String plan, boolean expired, List<String> modules,
                              Map<String, Object> quotas, String degradedNotice) {
        public boolean hasModule(String m) { return modules != null && modules.contains(m); }

        /** 语言数配额：quotas.locales；-1 → 不限（Integer.MAX_VALUE）；缺失 → 1；过期 → 1（降级）。 */
        public int localesQuota() {
            if (expired) return 1;
            Object v = (quotas == null) ? null : quotas.get("locales");
            int q = (v instanceof Number n) ? n.intValue() : 1;
            return q < 0 ? Integer.MAX_VALUE : q;
        }
    }

    public PlanService(SiteConfigService siteConfigService, StrapiClient client,
                       CacheService cache, ObjectMapper mapper) {
        this.siteConfigService = siteConfigService;
        this.client = client;
        this.cache = cache;
        this.mapper = mapper;
    }

    public Entitlement entitlement(String site) {
        String key = (site == null || site.isEmpty()) ? "default" : site;
        return cache.tryGetValue("entitlement:" + key,
            () -> fetch(key), new TypeReference<Entitlement>() {});
    }

    private Entitlement fetch(String site) {
        SiteConfiguration cfg = siteConfigService.getSiteConfig(site);
        String plan = (cfg.plan() == null || cfg.plan().isEmpty()) ? "standard" : cfg.plan();
        boolean expired = isExpired(cfg.expiresAt());

        JsonNode pe = readPlans();
        JsonNode planNode = pe.path("plans").path(plan);
        if (planNode.isMissingNode()) planNode = pe.path("plans").path("standard");

        List<String> modules = expired ? List.of() : strList(planNode.path("modules"));
        JsonNode quotasNode = planNode.path("quotas");
        Map<String, Object> quotas = (quotasNode.isMissingNode() || quotasNode.isNull())
            ? Map.of()
            : mapper.convertValue(quotasNode, new TypeReference<Map<String, Object>>() {});
        String notice = expired ? pe.path("degraded_notice").asText("").replace("{plan}", "basic") : "";
        return new Entitlement(plan, expired, modules, quotas, notice);
    }

    private boolean isExpired(String expiresAt) {
        if (expiresAt == null || expiresAt.isEmpty()) return false;
        try {
            return Instant.parse(expiresAt).isBefore(Instant.now());
        } catch (Exception e) {
            return false;
        }
    }

    private JsonNode readPlans() {
        try {
            JsonNode root = mapper.readTree(client.get("/api/plan-entitlements"));
            JsonNode data = root.path("data");
            if (data != null && data.isArray() && data.size() > 0) {
                return data.get(0);
            }
        } catch (Exception e) {
            // read failure → fall back to empty object (standard fallback below)
        }
        return mapper.createObjectNode();
    }

    private List<String> strList(JsonNode node) {
        List<String> out = new ArrayList<>();
        if (node != null && node.isArray()) node.forEach(n -> out.add(n.asText()));
        return out;
    }
}
