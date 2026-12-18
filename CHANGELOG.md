# Changelog

## 0.0.2

- Updated: The client is generated from the kernel's core contract `share/api/exponential-core.openapi.json`
  (schema `32822b8b68a6`, published by se7enxweb/exponential since `d867300022`, before `da5fb4df49c5`), the read API with the editorial, media and access feature sets. The scripts take
  `CONTRACT=core|extended` (default core).
- Added: The operations of the editorial, media and access feature sets: drafts, versions, diff, locks, locations,
  translations, approval, scheduling, preview tokens, uploads, image aliases and focal points, access checks.
- Updated: `GET /resolve` takes `urlAlias`; `path` is deprecated and still accepted.
- Updated: `Content` is one object schema instead of an `allOf`, every cacheable GET takes `If-None-Match`, and eztags
  fields carry `<field>_tags`.
- Added: `scripts/generate.py` generates every operation of the contract, GET, POST, PUT, PATCH and DELETE, with the JSON request body in the contract data (`:body` of an operation). A request body is a map with the kebab-case keywords of its schema, sent as `application/json` with the names of the contract; a list parameter is a vector, sent comma separated. The `:http-fn` request has `:body`.
- Added: `exp/resolve-alias` sends the address as `urlAlias` and as the deprecated `path`, so that older kernels that require `path` still answer.
- Updated: The generator reads the validation keywords, and a `oneOf` of several shapes or a list of types as any JSON value.

## 0.0.1

- Added: The Clojure client of the content REST API `/api/content/v1`, generated from the kernel's core contract
  (OpenAPI 3.1, schema da5fb4df49c5): the contract as data (`exponentialcms.contract`: every schema and every
  operation) and a function for every operation (`exponentialcms.api`).
- Added: A data-oriented client (`exponentialcms.core`): the client is a map, `invoke` takes an operation keyword and
  one map of parameters, answers are maps and vectors with the properties of the contract as kebab-case keywords and
  the headers of the answer as metadata (`response-meta`); `field` and `coerce` read a value as a type of the
  contract; `pages` and `items` follow the cursor of a list.
- Added: Requests through hato (the JDK's HttpClient) or a function of your own (`:http-fn`); language and image
  aliases for every request, bearer token or API key (`:token`, `:token-fn`), ETags (`:if-none-match`, 304), and
  errors as `ex-info` with the RFC 9457 problem details of the API and `Retry-After`.
- Added: The example `examples/children.clj`.
- Added: CI validates the contract, checks that the generated client is current, runs clj-kondo and the kaocha tests
  on Clojure 1.11 and 1.12 with JDK 11 to 25 (with a local server for the default HTTP client), builds the jar and
  checks REUSE; the Contract workflow regenerates the client from the kernel's current contract and opens a pull
  request; the Release workflow publishes a tag to GitHub releases and, with the deploy token, to Clojars as
  `earth.exponential/exponentialcms-client-clojure`.
