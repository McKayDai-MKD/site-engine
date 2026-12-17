# Working with Strapi

The engine renders what Strapi holds. This page is the guide for the CMS side: what to create
in Strapi, which fields the engine reads, how an editor builds a page, and how the two systems
call each other.

**The Strapi application is not in this repository.** The CMS this engine was built against is
private, and its content types are not published. What follows is the contract the engine
expects, read from the engine's code and from the realistic examples in
`src/test/resources/legacy-fixtures/`. The exact field layout of a given production CMS may
differ in fields the engine never reads.

- [Content types to create](#content-types-to-create)
- [How an editor builds a page](#how-an-editor-builds-a-page)
- [Calls between Strapi and the engine](#calls-between-strapi-and-the-engine)
- [Settings the engine reads](#settings-the-engine-reads)
- [Checking the set-up](#checking-the-set-up)

Field shapes below are not guessed: `page-home.json`, `page-news.json` and `data-sources.json`
in `src/test/resources/legacy-fixtures/` are the reference examples, and the test suite mocks the
same endpoints with WireMock.

## Content types to create

| Content type | REST path | Used for | Engine code |
|---|---|---|---|
| `pages` | `/api/pages` | one record per page and locale | `StrapiDataService`, `PageSlugService` |
| `page-layouts` | `/api/page-layouts` | the HTML shell around every page | `LayoutService` |
| `ui-components` | `/api/ui-components` | reusable components, written as HTML + Liquid | `LayoutService`, `ComponentReplacer` |
| `site-configs` | `/api/site-configs` | one record per site | `SiteConfigService`, `SiteRegistryService` |
| `section-registries` | `/api/section-registries` | which collection a page section may read | `SectionRegistryService` |
| `custom-forms` | `/api/custom-forms/` | form definitions | `FormService` |
| `custom-form-submissions` | `/api/custom-form-submissions` | leads submitted through the engine (**written by the engine**) | `FormSubmissionService` |
| `plan-entitlements` | `/api/plan-entitlements` | plans and quotas per site | `PlanService` |
| your own collections | e.g. `/api/products` | business data shown on pages | via data sources |

A ninth, older collection — `site-configuration` — is read only if it exists; see
[Settings](#settings-the-engine-reads) for how to rename or skip it.

### `pages`

| Field | What the engine does with it |
|---|---|
| `slug` | identifies the page; combined with the locale in the URL (`/{locale}/{slug}`) |
| `pageTemplateCode` | the page's own HTML, with Liquid tags where data goes |
| `dataSources` | repeatable component; each entry is one query the page needs |
| `variables` | values made available to the template |

Example, abbreviated from `legacy-fixtures/page-home.json`:

```json
{
  "documentId": "jpw3j6x4y4llgybght5b0anl",
  "slug": "home",
  "page_template_code": "<DynamicBanner />\n<RecommendedProducts />",
  "dataSources": [
    {
      "api_mapping_url": "/api/material-centers?populate=*&locale=zh-CN",
      "reference_identity_symbol": "downloads",
      "type": "Collection"
    }
  ],
  "variables": {}
}
```

(When Strapi returns snake_case keys, the engine accepts the camelCase spellings above as
well.)

A data source can be written in either of two forms:

- **Raw URL** — `apiMappingUrl` plus `referenceIdentitySymbol` and `type` (`Collection` or
  `MakeRandom`). The URL is passed to Strapi as written. A raw data source that returns one
  record rather than a list is marked with `referenceIdentitySymbolType: SingleObject`.
- **Structured** — `sourceType`, `collectionName`, `fields`, `filters`, `sort`, `pagination` and
  `referenceIdentitySymbol`. The engine compiles it into a REST query. Filter values can be
  `LITERAL`, `FROM_VARIABLE` or `FROM_QUERY_STRING`, which is how a detail page uses the slug
  from its URL.

`referenceIdentitySymbol` is the name the template uses: in the example above the records are
available as `downloads`. `MakeRandom` picks random records, used for things like "related products".

### `page-layouts`

The shell of every page: `<html>`, `<head>`, header and footer. Fields: `name`, `locale`,
`isDefault`, `templateCode`, `dataSources`. For each locale the engine picks the exact-locale
layout first, then the default one. Put `<page/>` where the page's own content should go. If the
collection is empty, the engine falls back to assembling a shell from `ui-components`.

### `ui-components`

| Field | What the engine does with it |
|---|---|
| `componentId` | becomes an HTML tag name; case is ignored (`ComponentID` is also accepted) |
| `templateCode` | HTML with Liquid |
| `defaultVariables` | fallback values, overridden by the tag's attributes |

To use a component in any template, write a tag named after it. Attributes become Liquid
variables, and `{content}` takes whatever is between the tags:

```html
<site-header brand="Example Co"></site-header>

<card title="Why us">
  <p>Written in the page, shown inside the card.</p>
</card>
```

Components can contain other components; the engine replaces the innermost first and stops
after ten levels. To embed a form defined in `custom-forms`, write
`<custom-form documentId="…"></custom-form>`.

### `site-configs`

One record per site. Fields read by the engine: `site` (the identifier used in the cache and in
filters), `defaultLocale`, `supportedLocales`, `brandName`, `domain`, `seoTitle`, `baseUrl`, and
`translations` (a key → text table, flat or nested per locale, available in templates as the
`translations` object and the `t` filter).

### `section-registries`

Maps a section of a page to the collection it may read (`section`, `collectionName`). A data
source that names a collection not listed here is rejected rather than rendered empty, so a broken
page is visible in the logs instead of silently shipping without its content. The engine has
built-in defaults for its own collections; Strapi rows add to or override them.

### `custom-forms` and `custom-form-submissions`

A `custom-forms` record holds `slug`, `dataFormId`, `submitButtonText`,
`submittedSuccessMessage`, `site` and `fields`. Each field has `name`, `label`, `type`, a
placeholder, and the messages shown when it is empty or badly formatted. Field types the engine
renders include text, text area, select, radio, checkbox, email, phone, number, date and file
upload.

Submissions are written by the engine, not by editors. A record carries the form it belongs to,
the submitted payload, the visitor's locale and site, and a status.

### `plan-entitlements`

One record with `plans`, `modules`, `quotas` and `degraded_notice`. It lets a multi-site platform
limit what each site may use — for example the number of locales — and switch a site to a
reduced page when its plan has expired. A single site can ignore it.

## How an editor builds a page

Nothing below needs a deploy of the engine.

1. **Create the page** in Strapi: choose a slug and write the page's template. Where content
   should appear, use Liquid: `{{ products }}`, `{% for item in products %} … {% endfor %}`.
2. **Add data sources**: for each block of content, add an entry and give it a
   `referenceIdentitySymbol` that matches the name used in the template.
3. **Add the page to each locale** that the site supports. The slug stays the same; the template
   and the data sources can differ per locale.
4. **Preview** (if the admin panel has the preview button wired up — see the next section): the
   engine renders the page straight from the CMS without touching the cache.
5. **Publish, then refresh the cache** so visitors get the new version. See below.

## Calls between Strapi and the engine

| Direction | Call | When |
|---|---|---|
| engine → Strapi | `GET /api/<collection>?…` with `Authorization: Bearer <cms.token>` | on every cache miss |
| engine → Strapi | `POST /api/custom-form-submissions?status=published` | when a visitor submits a form |
| Strapi → engine | `POST /api/cache/invalidate` | after content is published |
| Strapi admin → engine | `POST /internal-api/page/preview` | when an editor clicks preview |

The API token given to the engine needs **find** permission on every collection in the table
above and **create** on `custom-form-submissions`.

### Refreshing the cache after publish

The engine does not know when content changes. After publishing, call:

```http
POST /api/cache/invalidate
Content-Type: application/json

{ "prefixes": ["html:", "strapi:"] }
```

| Prefix | Clears |
|---|---|
| `html:` | rendered pages (and the "page missing" entries) |
| `strapi:` | every response cached from the Content API |
| `section-registry` | the section-to-collection mapping; clear this **and** `strapi:` after changing `section-registries` |

Strapi can send this from a lifecycle hook on the content types, or a small script can do it
after an import. The call returns an empty `200`; it has **no authentication**, so make it from
inside your network only.

### Previewing from the admin panel

The engine offers an endpoint that renders a page without reading the cache. It is meant to be
called by a custom preview button in the Strapi admin panel, shown in an iframe:

```http
POST /internal-api/page/preview
Content-Type: application/json

{ "locale": "en", "slug": "home", "site": "site-a" }
```

Optional fields: `itemSlug` for detail pages and `queryParams` to simulate a query string. The
response is the full HTML of the page, or `404` if the slug does not exist.

The button on the Strapi side is custom admin code and is not part of this repository. Like the
cache call, the endpoint has **no authentication**; keep it on an internal network.

## Settings the engine reads

Micronaut reads them from system properties or environment variables; no config file is bundled.

| Setting | Default | What it does |
|---|---|---|
| `cms.base-url` | `http://localhost:1337` | CMS base URL |
| `cms.token` | `test-token` | Content API token |
| `cms.auth-mode` | `bearer` | `bearer` sends `Authorization: Bearer <token>`; `x-api-token` is for an older headless CMS that used a custom header |
| `cms.site` | *(empty)* | Single-site mode: the site identifier used for every request |
| `cms.platform-domain` | *(empty)* | Multi-site mode: when set, the site is resolved from the request `Host` header instead of `cms.site` |
| `cms.site-scoped-collections` | *(empty)* | Comma-separated business collections that carry a `site` field and must be filtered by site. Empty means each site has its own CMS |
| `cms.page-slug-field` | `slug` | Which field of `pages` holds the slug |
| `cms.site-seo-config-collection` | `site-configuration` | Name of the older SEO settings collection |
| `seo.base-url` | `http://localhost:18080` | Base URL used when building canonical URLs and the sitemap |
| `redis.enabled` / `redis.uri` | `false` / `redis://localhost:6379` | Redis cache backend instead of the in-memory one. Enabling it requires `cms.site` or `cms.platform-domain` to be set, because cache keys are scoped per site |
| `mcp.enabled` / `mcp.token` | `false` / *(empty)* | Turns on `/mcp` and the bearer token it requires |

## Checking the set-up

Run these against a running engine; each one tells you which part is misconfigured.

| Request | Expected | If not |
|---|---|---|
| `GET /internal-api/sites` | JSON listing your `site-configs` | the token is wrong or the collection is empty |
| `GET /en/home` | the rendered page | check the slug exists for that locale, then the engine log for a rejected data source |
| `GET /sitemap.xml` | one `<url>` per published page and locale | `pages` could not be read |
| `GET /llms.txt` | a site summary | `site-configs` is missing `brandName` / `seoTitle` |
