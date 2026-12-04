# legacy-fixtures

Real-data test fixtures representing legacy Strapi data shapes.

## Two shapes

- **`data-sources.json`** — uses **camelCase** (`apiMappingUrl` / `referenceIdentitySymbol` / `type`).
  Parser-normalized shape consumed by `LegacyDataSourceParserTest` (T3).

- **`page-home.json` / `page-news.json`** — use **snake_case** (`api_mapping_url` / `reference_identity_symbol` / `type`).
  Strapi REST shape as returned by the CMS, consumed by `StrapiDataService` / `PageRenderer` tests (T6/T8).
