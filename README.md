# site-engine

A configuration-driven rendering engine that serves **multiple production websites from one JVM**.

Point it at a Strapi CMS and it renders server-side HTML with SEO metadata, sitemaps, structured
data, static assets and form handling — one codebase, N sites, *configured* rather than forked.

Java 17 · Micronaut 4.9 · Liquid templates · no frontend build step.

[![CI](https://github.com/McKayDai-MKD/site-engine/actions/workflows/ci.yml/badge.svg)](https://github.com/McKayDai-MKD/site-engine/actions/workflows/ci.yml)

## Architecture

### Inside the engine

<img src="assets/architecture.svg" alt="Diagram of the engine's internals: HTTP endpoints feed a six-step page pipeline that uses a shared cache and writes SEO output; Strapi and an email service are external" width="1120">

A request for `/{locale}/{slug}` runs through six steps in `PageRenderer`:

1. **Site resolver** — the `Host` header picks the site (or `cms.site` in single-site mode).
2. **Site config** — `site-configs` supplies the locales, brand and domain for that site.
3. **Page lookup** — `pages` is queried by slug and locale.
4. **Data sources** — every data source on the page is compiled into a Strapi REST query, fetched,
   and bound to its `referenceIdentitySymbol` so the template can reach it by name.
5. **Template engine** — custom component tags are replaced on the HTML DOM (jsoup), then Liquid
   fills the result (liqp). `LiquidProtector` keeps jsoup from mangling Liquid tags in between.
6. **Response** — HTML with JSON-LD, canonical and hreflang tags, ETag and gzip.

Steps 2–4 read through one cache (in-memory, or Redis through Lettuce). The cache also stores
finished HTML and a short "page missing" entry, so a bad URL does not hit the CMS on every request.

### In use

<img src="assets/deployment.svg" alt="Diagram of a deployment: visitors and an optional AI agent call site-engine, which reads content from Strapi, writes form leads back to it and is told to refresh its cache after editors publish; optional Redis and an email service sit next to it" width="1120">

The engine has no admin screen of its own. Editors work in Strapi; the engine only renders what
they publish:

| Who | Touches | Through |
|---|---|---|
| Visitors | `https://site-a.example.com/…` | a reverse proxy in front of the engine |
| Editors | Strapi admin panel | pages, components, data sources, site settings |
| Your CRM | `custom-form-submissions` in Strapi | leads submitted through the engine |
| An AI agent (optional) | `POST /mcp` | previews a page, renders a component, checks a query |

After content is published, Strapi (or a small script) calls `POST /api/cache/invalidate` so the
next request re-reads it. The full set-up on the CMS side is described in
**[docs/STRAPI.md](docs/STRAPI.md)**.

### The problem it solves

The usual way to run ten marketing sites is to copy the first one nine times. Six months later
every fix has to be applied ten times, and the tenth copy is always the one nobody remembers
to update.

This engine takes the opposite position: **a site is data, not code.** Page structure, component
order, copy and per-locale settings all live in the CMS. The engine reads them and renders.
Adding a site means adding a CMS entry, not a repository.

Everything that would normally be a hard-coded block — the product grid, the FAQ, the
breadcrumb — is a **data source with a query**, referenced by name from the template. That is
what makes one page definition work across sites with different catalogues.

## What's in here

| Package | What it does |
|---|---|
| `controller/` | `Page`, `PagePreview`, `Site`, `Seo`, `Sitemap`, `StaticFile`, `Captcha`, `CustomForm`, `Img`, `Cache` |
| `datasource/` | Query model over the CMS: filters, field selection, pagination, sorting, per-site overrides |
| `render/` | Liquid template pipeline; protects Liquid tags from being mangled by HTML serialisation |
| `cache/` | `Cache` interface with in-memory and Redis (Lettuce) backends; per-key lock against cache stampedes |
| `service/` | Page rendering, site registry, SEO output (`SeoService`), forms, images, translations, rate limiting |
| `section/` | Registry that maps a page section to a business collection |
| `mcp/` | JSON-RPC endpoint exposing three tools to AI agents |

158 Java files. Tests are WireMock-based — no live CMS needed.

## HTTP endpoints

| Endpoint | Who calls it | Purpose |
|---|---|---|
| `GET /{locale}/{slug}` and `/{locale}/{slug}/{itemSlug}` | visitors | the page itself |
| `GET /` and `GET /{locale}` | visitors | redirect to `/{locale}/home` |
| `GET /sitemap.xml`, `GET /robots.txt` | crawlers | built from the published pages |
| `GET /llms.txt`, `GET /jsonld` | AI crawlers | site summary for LLMs; Organization JSON-LD |
| `GET /static/{path}` | visitors | static files from `wwwroot/` |
| `GET /img/{ref}?width=…&format=…` | visitors | resized images, derived on demand and cached |
| `POST /{locale}/internal-api/custom-form` | visitors | form submission (urlencoded or multipart) |
| `POST /internal-api/page/preview` | Strapi admin | renders a page without reading the cache |
| `GET /internal-api/sites`, `/internal-api/sites/{site}` | internal tooling | lists the sites the engine knows |
| `POST /api/cache/invalidate` | Strapi, after publish | drops cached entries by key prefix |
| `POST /mcp` | AI agents | JSON-RPC: `initialize`, `tools/list`, `tools/call` |

Two groups need care in a deployment:

- **The `internal-api/*` routes and `/api/cache/invalidate` have no authentication.** They are
  meant to sit on an internal network or behind a reverse proxy that restricts access. Do not
  expose them to the public internet.
- **`/mcp` is off by default** (`mcp.enabled=false`). When enabled it requires
  `Authorization: Bearer <mcp.token>`.

## Working with Strapi

The engine holds no schema of its own. It reads these collections from Strapi's Content API:
`pages`, `page-layouts`, `ui-components`, `site-configs`, `section-registries`, `custom-forms`,
`custom-form-submissions`, `plan-entitlements`, and any business collection a page's data sources
point at. It writes to one: `custom-form-submissions`.

**The Strapi application itself is not part of this repository.** The production CMS it was built
with is private, so what is published here is the contract between the two sides:

- [docs/STRAPI.md](docs/STRAPI.md) — what to create in Strapi, the fields the engine reads, how
  editors build a page, and the calls between the two systems (publish, preview, form leads).
- `src/test/resources/legacy-fixtures/` — realistic `pages` and data-source entries showing the
  expected shapes.

## Running it

```bash
# requires JDK 17+
mvn test                 # runs the suite against a mocked CMS
mvn package              # builds target/site-engine-0.1.0.jar
java -jar target/site-engine-0.1.0.jar
```

Or build the image (it does the same build and runs the jar; the image exposes port 18080):

```bash
docker build -t site-engine .
```

No port is hard-coded: the jar listens on Micronaut's default port unless you set
`micronaut.server.port`.

To serve a real site you need a Strapi instance exposing the expected collections, plus:

```properties
cms.base-url=https://your-cms.example.com
cms.token=<content-api token>
```

Site definitions, menus and page compositions are read from the CMS at runtime — there is no
configuration file listing your sites. All other settings, with defaults, are listed in
[docs/STRAPI.md](docs/STRAPI.md#settings-the-engine-reads).

## Letting an AI agent build pages

The engine ships a small MCP endpoint so a model can work on pages the way an editor does — see
the result before anything is saved. Three tools are exposed:

| Tool | Input | Returns |
|---|---|---|
| `site_preview_page` | `locale`, `slug`, `site`, optional `itemSlug`, `queryParams` | the rendered HTML, read fresh from the CMS; `missing: true` if the page does not exist |
| `site_render_component` | `locale`, `componentId`, optional `variables` | the HTML of one `ui-components` entry |
| `site_compile_datasource` | a data-source definition, optional `locale`, `site` | the Strapi REST query it compiles to, or the error |

The endpoint speaks plain JSON-RPC over HTTP; nothing here depends on a specific agent framework.

```bash
curl -X POST http://localhost:8080/mcp \
  -H "Authorization: Bearer $MCP_TOKEN" -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"site_preview_page","arguments":{"locale":"en","slug":"home","site":"site-a"}}}'
```

To turn it on, set `mcp.enabled=true` and `mcp.token` to a long random value.

## Design notes

**Server-rendered, no hydration.** The output is HTML. There is no client-side router and no
frontend build step; if a component needs to be interactive it ships a small script.

**Liquid over Thymeleaf.** Templates here are edited by people who also edit the CMS, so the
syntax has to survive a copy-paste from documentation. It also means a template can be stored
*in* the CMS and previewed without a deploy.

**Caching is explicit.** CMS reads go through one cache with a configured default TTL, and entries
that need a different lifetime get their own. Nothing is cached "because it's usually fast".

**One process per host, many sites.** Site resolution happens per request from the `Host`
header. This keeps memory predictable on small machines, at the cost of one noisy neighbour
being able to affect everyone.

**Failing loudly on bad queries.** A data source that names an unknown collection is rejected
instead of returning an empty block, so a broken page shows up in the logs rather than quietly
shipping without its content.

## Status

`0.1.0` — extracted from a private production system that serves several live sites. What was
removed before publishing: client site configurations, the Strapi application and its data,
deployment specifics, and the internal notes that referenced them. The engine code itself is
unchanged.

Not published to Maven Central. No API stability promise yet — this is a working system made
readable, not a framework looking for users.

## Related repository

[mcp-workflow-engine](https://github.com/McKayDai-MKD/mcp-workflow-engine) is a separate workflow
engine with its own Strapi application. Its documentation mentions a `site-engine` endpoint
(`/api/site-engine/content/build`); that is a plugin in a private system, **not** this rendering
engine. The two share a name but no code.

## License

MIT — see [LICENSE](LICENSE).
