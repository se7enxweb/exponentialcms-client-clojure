# exponentialcms-client-clojure

The Clojure client of the [Exponential](https://github.com/se7enxweb/exponential) content REST API
(`/api/content/v1`), generated from the kernel's headless contract: the OpenAPI 3.1 document every installation serves
at `/api/openapi.json` and the kernel keeps as `share/api/exponential-core.openapi.json` (copied to `schema/`, with
its source commit and schema hash in `schema/SOURCE.json`).

Data in, data out: a client is a map, an operation is a keyword, its parameters are one map, and an answer is plain
Clojure maps and vectors, with the headers of the answer as its metadata. Requests go through
[hato](https://github.com/gnarroway/hato) (the JDK's `java.net.http.HttpClient`, pooled connections) or any function
you hand it; JSON through [jsonista](https://github.com/metosin/jsonista). Every failure is an `ex-info` with the
RFC 9457 problem details of the API in its `ex-data`.

Nothing in `src/exponentialcms/contract.clj` and `src/exponentialcms/api.clj` is written by hand: `scripts/generate.sh`
generates them from the contract, and CI fails when the committed code differs from what the contract generates. The
Contract workflow takes the kernel's current contract every day, validates it as OpenAPI 3.1, regenerates the client
and opens a pull request.

## Install

deps.edn:

```clojure
earth.exponential/exponentialcms-client-clojure {:mvn/version "0.0.1"}
```

Leiningen: `[earth.exponential/exponentialcms-client-clojure "0.0.1"]`. Until the library is on
[Clojars](https://clojars.org/earth.exponential/exponentialcms-client-clojure), take it from git:

```clojure
io.github.se7enxweb/exponentialcms-client-clojure {:git/tag "v0.0.1" :git/sha "<the commit of the tag>"}
```

Clojure 1.11 or later on JDK 11 or later. CI tests Clojure 1.11 and 1.12 on JDK 11, 17, 21 and 25.

## Use

```clojure
(require '[exponentialcms.core :as exp]
         '[exponentialcms.api :as api])

(def client
  (exp/client "https://www.example.com/api/content/v1"
              {:language "eng-GB" :token (System/getenv "EXPONENTIAL_API_KEY")}))

(doseq [item (:items (api/list-children client 2 {:limit 10 :sort :published :order :desc}))]
  (println (:id item) (:name item) (:class-identifier item))
  (when-let [image (exp/field item "image" "Image")]
    (println "  image" (:url image))))

(try
  (:name (api/get-content client 57))
  (catch clojure.lang.ExceptionInfo e
    (if (exp/not-found? e) "not there, or not readable" (throw e))))
```

- Every operation of the contract is a function of `exponentialcms.api`: the client, the required parameters, and
  a map of the optional ones (`:limit`, `:cursor`, `:sort`, `:order`, `:lang`, `:image-aliases`, `:if-none-match`
  ...). Enum parameters take keywords (`:sort :class-identifier`) or the value as the API writes it
  (`"CLASS_IDENTIFIER"`); a comma separated parameter takes a collection of strings too (`:class ["article" "folder"]`).
- The same as data: `(exp/invoke client :get-content {:content-id 57 :lang "eng-GB"})`.
  `exponentialcms.contract/operations` has every operation (method, path, parameters, the type it answers) and
  `exponentialcms.contract/schemas` every schema; `(exp/request-for client :get-content {:content-id 57})` is the
  request without sending it.
- An answer is data: the properties the contract names become kebab-case keywords (`remoteId` is `:remote-id`), every
  other key stays the string the API sent: the attribute identifiers of `:fields` (`(get-in content [:fields
  "title"])`) and properties a newer installation adds. Enum values and dates stay the strings of the API;
  `exp/parse-date-time` reads a date as a `java.time.OffsetDateTime`.
- `(exp/field content "image" "Image")` reads a field as a type of the contract (`"RichText"`,
  `[:array [:ref "ContentReference"]]` ...), and `(exp/coerce "Image" json)` any JSON value.
- `(exp/response-meta value)` is the headers of the answer: `:status`, `:etag`, `:schema` (`X-Exponential-Schema`),
  `:cache-tags`, `:request-id`, `:rate-limit-remaining` and `:headers` (every header, lower case names).
- `(exp/items #(api/list-children client 2 {:limit 50 :cursor %}))` is a lazy sequence of every item, page by page
  (`exp/pages` gives the pages).
- The options of `exp/client`: `:language` and `:image-aliases` (every request reads them unless it passes its own;
  `nil` leaves them out), `:token` (a personal API key `expk_...` or an OAuth2 access token; without one the
  requests run as the anonymous user) or `:token-fn` (called for every request), `:user-agent`, `:timeout-ms`
  (30000), `:connect-timeout-ms` (10000) and `:http-fn`. Printing a client never shows the token.

### Errors

Every failure is an `ex-info`; `(exp/error-kind e)` says what went wrong and `ex-data` has the rest:

| kind | when | `ex-data` |
|---|---|---|
| `:api` | the API answered with a problem (RFC 9457) | `:status`, `:problem` (`:code`, `:title`, `:detail`, `:request-id` ...), `:retry-after`, `:meta` |
| `:not-modified` | 304: the ETag of `:if-none-match` is current | `:meta` |
| `:status` | another status, without a problem | `:status`, `:body`, `:meta` |
| `:decode` | the answer is not JSON | `:status`, `:body` |
| `:transport` | no answer (the cause is the exception) | `:url` |
| `:invalid-argument` | a parameter that is missing, unknown or of the wrong type; nothing was sent | `:parameter`, `:value` |

`exp/not-found?`, `exp/rate-limited?` and `exp/not-modified?` answer the usual questions.

### ETags

```clojure
(let [content (api/get-content client 57)
      etag (:etag (exp/response-meta content))]
  (try
    (api/get-content client 57 {:if-none-match etag})
    (catch clojure.lang.ExceptionInfo e
      (if (exp/not-modified? e) content (throw e)))))
```

### Tests of your own

`:http-fn` replaces the HTTP client: a function of `{:method :url :headers :timeout-ms}` that returns
`{:status :headers :body}`, the body as a string.

```clojure
(def client
  (exp/client "https://www.example.com/api/content/v1"
              {:http-fn (fn [_request]
                          {:status 200 :headers {"content-type" "application/json"}
                           :body "{\"id\":57,\"name\":\"About us\"}"})}))
```

The example lists the content below a location, page by page:

```sh
clojure -M examples/children.clj https://www.example.com/api/content/v1 2 eng-GB
```

Every answer carries the server's schema hash; `(exp/schema-matches? value)` compares it with `exp/schema-hash`, the
hash this client was generated from, to know when the client should be regenerated.

## Your own classes

This client covers the kernel's core contract: the operations and value types every installation has. A class's
content comes with its fields as JSON values keyed by their attribute identifiers. For a client of your site's own
classes, point the generator at its document: `scripts/generate.sh` with `schema/exponential-core.openapi.json`
replaced by `https://www.example.com/api/openapi.json`.

## Development

```sh
scripts/generate.sh          # the generated namespaces, from schema/
clojure -M:test              # kaocha
clojure -M:lint              # clj-kondo
clojure -T:build jar         # target/exponentialcms-client-clojure-<version>.jar and its pom
```

## Other clients

The same contract, generated for other platforms. The contract itself is described in the
[headless guides](https://github.com/se7enxweb/exponential/tree/main/doc/eng-us/headless) and on
[eZpedia](https://ezpedia.exponential.earth/en/exp/headless).

- Go: [github.com/se7enxweb/exponentialcms-client-go](https://pkg.go.dev/github.com/se7enxweb/exponentialcms-client-go)
- TypeScript: [@exponentialcms/client-typescript](https://www.npmjs.com/package/@exponentialcms/client-typescript) on npm
- Python: [exponentialcms-client](https://pypi.org/project/exponentialcms-client/) on PyPI
- Rust: [exponentialcms-client](https://crates.io/crates/exponentialcms-client) on crates.io
- Kotlin and Java: [earth.exponential:exponentialcms-client](https://central.sonatype.com/artifact/earth.exponential/exponentialcms-client) on Maven Central
- Elixir and Erlang: [exponentialcms_client](https://hex.pm/packages/exponentialcms_client) on Hex
- Ruby: [exponentialcms-client](https://rubygems.org/gems/exponentialcms-client) on RubyGems
- .NET: [ExponentialCMS.Client](https://www.nuget.org/packages/ExponentialCMS.Client) on NuGet
- Lua: [exponentialcms-client-lua](https://github.com/se7enxweb/exponentialcms-client-lua), for OpenResty, plain Lua and Neovim
- Dart and Flutter: [exponentialcms_client](https://pub.dev/packages/exponentialcms_client) on pub.dev
- PHP: [se7enxweb/exponentialcms-client-php](https://packagist.org/packages/se7enxweb/exponentialcms-client-php) on Packagist
- Swift and Objective-C: [exponentialcms-client-swift](https://swiftpackageindex.com/se7enxweb/exponentialcms-client-swift) for Swift Package Manager
- C++/Qt (KDE): [exponentialcms-client-qt](https://github.com/se7enxweb/exponentialcms-client-qt)
- Vala/GObject (GNOME): [exponentialcms-client-vala](https://github.com/se7enxweb/exponentialcms-client-vala)
- Haiku: [exponentialcms-client-haiku](https://github.com/se7enxweb/exponentialcms-client-haiku), native C++ on the Network Kit
- Amiga: [exponentialcms-client-amiga](https://github.com/se7enxweb/exponentialcms-client-amiga), AmigaOS 3.x, 4.x and MorphOS

## Versions

The first version is 0.0.1 (`VERSION`, and `exp/version`). A version is a tag `v<version>` on `main`; a published
version is never changed or replaced. The supported Clojure (1.11) and JDK (11) only move up in a new version.

## Licensing

MIT OR LGPL-2.1-or-later OR GPL-2.0-or-later, at your choice. See
[LICENSING.md](https://github.com/se7enxweb/exponentialcms-client-clojure/blob/main/LICENSING.md).
