# What the engine expects from the CMS

The engine is configuration-driven: it holds no schema of its own and reads everything from a
Strapi content API. That also means a fresh Strapi install will not serve a site until the
collections below exist. **The content-type definitions themselves are not in this repository**,
so this page is the contract: what the engine calls, what it needs back, and which setting
controls it.

Field shapes are not guessed here. The realistic examples are the test fixtures:

- [`src/test/resources/legacy-fixtures/page-home.json`](../src/test/resources/legacy-fixtures/page-home.json)
  and `page-news.json` — a `pages` entry as Strapi returns it (snake_case keys)
- [`src/test/resources/legacy-fixtures/data-sources.json`](../src/test/resources/legacy-fixtures/data-sources.json)
  — data-source entries (camelCase keys)

## Settings

Micronaut reads them from system properties / environment variables; nothing is bundled as a
config file.

| Setting | Default | What it does |
|---|---|---|
| `cms.base-url` | `http://localhost:1337` | CMS base URL |
| `cms.token` | `test-token` | Content API token |
| `cms.auth-mode` | `bearer` | `bearer` sends `Authorization: Bearer <token>`; `x-api-token` is for an older headless CMS that used a custom header |
| `cms.site` | *(empty)* | Single-site mode: the site identifier used for every request |
| `cms.platform-domain` | *(empty)* | Multi-site mode: when set, the site is resolved from the request `Host` header instead of `cms.site` |
| `cms.site-scoped-collections` | *(empty)* | Comma-separated business collections that carry a `site` field and must be filtered by site. Empty means each site has its own CMS |
| `cms.page-slug-field` | `slug` | Which field of `pages` holds the slug |
| `cms.site-seo-config-collection` | `site-configuration` | Collection name of the legacy SEO settings singleton |
| `seo.base-url` | `http://localhost:18080` | Base URL used when building canonical URLs and the sitemap |
| `redis.enabled` / `redis.uri` | `false` / `redis://localhost:6379` | Redis cache backend instead of the in-memory one. Enabling it requires `cms.site` or `cms.platform-domain` to be set, because cache keys are scoped per site |

## Collections the engine reads

| REST path | Purpose | Key fields / behaviour | Code |
|---|---|---|---|
| `/api/site-configs` | Per-site configuration: domain, SEO title, default locale | Filtered with `filters[site][$eq]=<site>` | `service/SiteConfigService` |
| `/api/site-configuration` | Legacy singleton holding SEO settings | Read with `populate[SiteSEOConfig]`; collection name is configurable | `service/SiteConfigurationLegacyService` |
| `/api/pages` | Page definitions: slug, locale, template and data sources | Looked up by `filters[<slug field>][$eq]` + `locale`; listed with `pagination[pageSize]=100`. Fixture fields: `slug`, `page_template_code`, `dataSources`, `variables` | `service/StrapiDataService`, `service/PageSlugService` |
| `/api/page-layouts` | Page layouts | Read with `pagination[pageSize]=100` | `service/LayoutService` |
| `/api/ui-components` | UI components rendered with Liquid | Fetched per `locale` | `service/LayoutService` |
| `/api/section-registries` | Registry mapping a section to a business collection | Entries carry `collectionName` and `section` | `section/SectionRegistryService` |
| `/api/custom-forms/` | Form definitions (field types such as text, select, radio, upload) | Looked up per form | `service/FormService` |
| `/api/custom-form-submissions` | Form submissions | **Written** by the engine; read with `?status=published` | `service/FormSubmissionService` |
| `/api/plan-entitlements` | Plans, modules and quotas; drives degraded mode | Top-level `locales`, `plans`, `quotas` | `service/PlanService` |
| `/api/products` | Example of a business collection | Queried by `documentId` with `populate=*`; used as the model for your own collections | `service/PageRenderer` |

Any other collection is a *business collection*: it is not named in the code. A page's
`dataSources` entries point at it by URL (`apiMappingUrl`) and the template reaches it through
the `referenceIdentitySymbol`, so adding a product catalogue or a news feed needs no change to the
engine.

## How a request is resolved

1. The `Host` header (or `cms.site` in single-site mode) picks the site.
2. `/api/site-configs` supplies the site's settings and allowed locales.
3. `/api/pages` is queried for the slug and locale; `plan-entitlements` may switch the page to a
   degraded layout.
4. Each data source is fetched from the CMS (through the cache), rendered with the Liquid
   template and returned as HTML with JSON-LD, canonical and hreflang tags.

## Related repository

[mcp-workflow-engine](https://github.com/McKayDai-MKD/mcp-workflow-engine) is a separate workflow
engine with its own Strapi application. Its documentation mentions a `site-engine` endpoint
(`/api/site-engine/content/build`) on an internal CMS; that is a plugin in that private system,
**not** this rendering engine. The two share a name but no code.
