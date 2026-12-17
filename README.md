# site-engine

A configuration-driven rendering engine that serves **multiple production websites from one JVM**.

Point it at a headless CMS, and it renders server-side HTML with SEO metadata, sitemaps,
structured data, static assets and form handling — one codebase, N sites, *configured* rather
than forked.

Java 17 · Micronaut 4.9 · Liquid templates · no frontend build step.

[![CI](https://github.com/McKayDai-MKD/site-engine/actions/workflows/ci.yml/badge.svg)](https://github.com/McKayDai-MKD/site-engine/actions/workflows/ci.yml)


---

## The problem it solves

The usual way to run ten marketing sites is to copy the first one nine times. Six months later
every fix has to be applied ten times, and the tenth copy is always the one nobody remembers
to update.

This engine takes the opposite position: **a site is data, not code.** Page structure, component
order, copy, menus, redirects, per-locale settings — all of it lives in the CMS. The engine reads
it and renders. Adding a site means adding a CMS entry, not a repository.

## How it works

```mermaid
flowchart TD
    A["Strapi content-api<br/>collections · components · site config · redirects"] --> B["DataSource layer<br/>filters · relation resolution · per-site overrides"]
    B <--> C["Cache<br/>in-memory | Redis (Lettuce)"]
    B --> D["Renderer<br/>jsoup parses the shell → liqp fills Liquid"]
    E["Host header"] --> F["Site registry<br/>resolves site from request"]
    F --> B
    F --> D
    D --> G["Response<br/>HTML · JSON-LD · sitemap.xml · robots.txt · llms.txt<br/>ETag · gzip"]
    H["Static files"] --> G
```

Everything that would normally be a hard-coded block — the product grid, the FAQ, the
breadcrumb — is a **data source with a query**, referenced by name from the template. That is
what makes one page definition work across sites with different catalogues.

## What's in here

| Area | What it does |
|---|---|
| `datasource/` | Query model over the CMS: filters, field selection, pagination, relations, per-site overrides |
| `render/` | Liquid template pipeline; protects Liquid tags from being mangled by HTML serialisation |
| `controller/` | `Page`, `PagePreview`, `Site`, `Seo`, `Sitemap`, `StaticFile`, `Captcha`, `CustomForm` |
| `cache/` | `Cache` interface with in-memory and Redis (Lettuce) backends |
| `seo/` | Canonical URLs, hreflang pairs, JSON-LD graph, `llms.txt` generation |
| `service/` | Site registry, config resolution, image proxying |

158 Java files. Tests are WireMock-based — no live CMS needed.

## Running it

```bash
# requires JDK 17+
mvn test                 # runs the suite against a mocked CMS
mvn package              # builds target/site-engine-0.1.0.jar
java -jar target/site-engine-0.1.0.jar
```

To serve a real site you need a Strapi instance exposing the expected collections (listed in
[docs/CMS-CONTRACT.md](docs/CMS-CONTRACT.md)), plus:

```properties
cms.base-url=https://your-cms.example.com
cms.token=<content-api token>
```

Site definitions, menus and page compositions are read from the CMS at runtime — there is no
configuration file listing your sites.

## Design notes

**Server-rendered, no hydration.** The output is HTML. There is no client-side router and no
frontend build step; if a component needs to be interactive it ships a small script.

**Liquid over Thymeleaf.** Templates here are edited by people who also edit the CMS, so the
syntax has to survive a copy-paste from documentation. It also means a template can be stored
*in* the CMS and previewed without a deploy.

**Caching is explicit.** Every data source declares its TTL. Nothing is cached "because it's
usually fast" — a stale product price is worse than a slow page.

**One process per host, many sites.** Site resolution happens per request from the `Host`
header. This keeps memory predictable on small machines, at the cost of one noisy neighbour
being able to affect everyone.

## Status

`0.1.0` — extracted from a private production system that serves several live sites. What was
removed before publishing: client site configurations, deployment specifics, and the internal
notes that referenced them. The engine code itself is unchanged.

Not published to Maven Central. No API stability promise yet — this is a working system made
readable, not a framework looking for users.

## License

MIT.
