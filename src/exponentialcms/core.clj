(ns exponentialcms.core
  "The client of the Exponential content REST API (/api/content/v1), as data.

  A client is a map (client), an operation is a keyword of exponentialcms.contract/operations, its parameters are
  one map keyed by the kebab-case keyword of each parameter (invoke), and an answer is Clojure data: the properties
  the contract names become kebab-case keywords (remoteId is :remote-id), every other key stays the string the API
  sent (the attribute identifiers of :fields, the keys of a newer server). The headers of the answer are the
  metadata of the value (response-meta). Every failure is an ex-info whose ex-data has :exponentialcms/error
  (error-kind) and, for an error of the API, the RFC 9457 problem as :problem."
  (:require [clojure.string :as str]
            [exponentialcms.contract :as contract]
            [jsonista.core :as json])
  (:import (java.net URLEncoder)
           (java.time OffsetDateTime ZonedDateTime Duration)
           (java.time.format DateTimeFormatter)))

(def version
  "The version of this client."
  "0.0.2")

(def schema-hash
  "The schema hash of the contract this client was generated from."
  contract/schema-hash)

(def ^:private accept "application/json, application/problem+json")

;; Errors

(defn- failure
  ([kind message data] (failure kind message data nil))
  ([kind message data cause]
   (ex-info message (assoc data :exponentialcms/error kind) cause)))

(defn error-data
  "The ex-data of an error of this client (or the map itself)."
  [error]
  (if (map? error) error (ex-data error)))

(defn error-kind
  "What went wrong: :api (an answer of the API with its :problem), :not-modified (304 for :if-none-match),
  :status (an unexpected status without a problem), :decode (an answer that is not the JSON the contract
  promises), :transport (no answer) or :invalid-argument; nil for another exception."
  [error]
  (:exponentialcms/error (error-data error)))

(defn not-found?
  "The content is not there, or the user may not read it (404)."
  [error]
  (let [data (error-data error)]
    (boolean (and (:exponentialcms/error data)
                  (or (= "not_found" (get-in data [:problem :code])) (= 404 (:status data)))))))

(defn rate-limited?
  "Over the rate limit (429); :retry-after has the seconds to wait when the API said so."
  [error]
  (let [data (error-data error)]
    (boolean (and (:exponentialcms/error data)
                  (or (= "rate_limited" (get-in data [:problem :code])) (= 429 (:status data)))))))

(defn not-modified?
  "The ETag of :if-none-match is still current (304): the value the caller has is the current one."
  [error]
  (= :not-modified (error-kind error)))

;; Coercion of the answers

(defn- schema! [name]
  (or (get contract/schemas name)
      (throw (failure :invalid-argument (str "the contract has no schema " name) {:schema name}))))

(declare coerce)

(defn- coerce-object [{:keys [properties additional]} value]
  (if-not (map? value)
    value
    (let [by-key (into {} (map (fn [[_ p]] [(:key p) p])) properties)]
      (reduce-kv (fn [m k v]
                   (if-let [p (if (keyword? k) (by-key k) (get properties k))]
                     (assoc m (:key p) (coerce (:type p) v))
                     (assoc m k (if additional (coerce additional v) v))))
                 {}
                 value))))

(defn coerce
  "Reads a JSON value (with string keys, as the API sends it) as a type of the contract: a schema name
  (\"Image\") or a type as exponentialcms.contract writes it ([:array [:ref \"ContentReference\"]]). The properties
  of the schema become their kebab-case keywords; values that are already coerced stay as they are."
  [type value]
  (cond
    (nil? value) nil
    (string? type) (coerce [:ref type] value)
    (keyword? type) value
    (map? type) (coerce-object type value)
    :else (let [[head arg] type]
            (case head
              :ref (coerce (schema! arg) value)
              :nullable (coerce arg value)
              :array (if (sequential? value) (mapv #(coerce arg %) value) value)
              :enum value))))

(defn field
  "The field of a content, by its attribute identifier (a string or a keyword), read as a type of the contract
  (coerce): (field content \"image\" \"Image\"). Without a type, the JSON value as the API sent it. nil when the
  content has no such field, or it is empty."
  ([content identifier]
   (get (:fields content) (name identifier)))
  ([content identifier type]
   (coerce type (field content identifier))))

(defn parse-date-time
  "A date-time of the API (\"2026-12-04T10:00:00+00:00\") as a java.time.OffsetDateTime; nil for nil."
  [text]
  (when text (OffsetDateTime/parse text)))

;; The client

(defn- default-http-fn
  "Sends a request with the JDK's java.net.http.HttpClient, through hato (one pooled HttpClient per client)."
  [{:keys [connect-timeout-ms]}]
  (let [http-client (delay ((requiring-resolve 'hato.client/build-http-client)
                            {:connect-timeout connect-timeout-ms :redirect-policy :normal}))]
    (fn [{:keys [method url headers body timeout-ms]}]
      (let [response ((requiring-resolve 'hato.client/request)
                      (cond-> {:method method :url url :headers headers :timeout timeout-ms
                               :http-client @http-client :as :string :throw-exceptions? false}
                        body (assoc :body body)))]
        (select-keys response [:status :headers :body])))))

(defn client
  "A client of the API at base-url (\"https://www.example.com/api/content/v1\"). Options:

    :language           the translation every request reads unless it passes its own :lang (\"eng-GB\")
    :image-aliases      the image aliases every request lists unless it passes its own (\"small,large\" or a
                        collection of names)
    :token              a personal API key (expk_...) or an OAuth2 access token, sent as the bearer token;
                        without one the requests run as the anonymous user
    :token-fn           instead of :token, a function of no arguments that returns the token for each request
                        (an OAuth2 token that is refreshed)
    :user-agent         the User-Agent (default exponentialcms-client-clojure/<version>)
    :timeout-ms         the time a request may take (default 30000)
    :connect-timeout-ms the time a connection may take (default 10000)
    :http-fn            sends a request instead of hato: a function of {:method :url :headers :body :timeout-ms}
                        (:body, the JSON text of the request body, only when there is one) that returns
                        {:status :headers :body} with the body as a string (tests, another HTTP client)

  The client is a map; the token is kept in a function, so printing the client never shows it."
  ([base-url] (client base-url {}))
  ([base-url {:keys [language image-aliases token token-fn user-agent timeout-ms connect-timeout-ms http-fn]
              :or {timeout-ms 30000 connect-timeout-ms 10000}}]
   (when-not (and (string? base-url) (re-find #"^https?://" base-url))
     (throw (failure :invalid-argument "the base URL is not an http or https URL" {:base-url base-url})))
   {::base-url (str/replace base-url #"/+$" "")
    ::language language
    ::image-aliases (if (coll? image-aliases) (str/join "," image-aliases) image-aliases)
    ::token-fn (or token-fn (when token (constantly token)))
    ::user-agent (or user-agent (str "exponentialcms-client-clojure/" version))
    ::timeout-ms timeout-ms
    ::http-fn (or http-fn (default-http-fn {:connect-timeout-ms connect-timeout-ms}))}))

;; Requests

(defn- operation! [op-key]
  (or (get contract/operations op-key)
      (throw (failure :invalid-argument (str "the contract has no operation " op-key) {:operation op-key}))))

(defn- invalid [op-key param value]
  (failure :invalid-argument
           (str "the parameter " (:key param) " of " (name op-key) " is not " (pr-str (:type param)) ": " (pr-str value))
           {:operation op-key :parameter (:key param) :value value}))

(defn- enum-match [values v]
  (let [wanted (str/replace (str/lower-case (name v)) "-" "_")]
    (some #(when (= wanted (str/replace (str/lower-case %) "-" "_")) %) values)))

(defn- param-text [op-key param v]
  (let [t (:type param)
        t (if (and (vector? t) (= :nullable (first t))) (second t) t)]
    (cond
      ;; a list, comma separated (style form, explode false)
      (and (vector? t) (= :array (first t)))
      (if (sequential? v)
        (str/join "," (map #(param-text op-key (assoc param :type (second t)) %) v))
        (param-text op-key (assoc param :type (second t)) v))

      (and (vector? t) (= :enum (first t)))
      (cond (string? v) v
            (keyword? v) (or (enum-match (second t) v) (throw (invalid op-key param v)))
            :else (throw (invalid op-key param v)))
      (= :integer t) (if (integer? v) (str v) (throw (invalid op-key param v)))
      (= :number t) (if (number? v) (str v) (throw (invalid op-key param v)))
      (= :boolean t) (if (boolean? v) (str v) (throw (invalid op-key param v)))
      (#{:string :date-time} t) (cond (string? v) v
                                      (keyword? v) (name v)
                                      (and (sequential? v) (every? string? v)) (str/join "," v)
                                      :else (throw (invalid op-key param v)))
      :else (throw (invalid op-key param v)))))

(defn- json-value
  "A value of the request body as the JSON the contract describes: the kebab-case keywords of the properties of the
  schema become their names in the contract (:new-parent-node-id is \"newParentNodeId\"), other keys and values stay."
  [type value]
  (cond
    (nil? value) nil
    (string? type) (json-value [:ref type] value)
    (map? type) (if (map? value)
                  (let [by-key (into {} (map (fn [[prop p]] [(:key p) [prop p]])) (:properties type))]
                    (reduce-kv (fn [m k v]
                                 (if-let [[prop p] (by-key k)]
                                   (assoc m prop (json-value (:type p) v))
                                   (assoc m (if (keyword? k) (name k) k)
                                          (if (:additional type) (json-value (:additional type) v) v))))
                               {}
                               value))
                  value)
    (vector? type) (let [[head arg] type]
                     (case head
                       :ref (json-value (schema! arg) value)
                       :nullable (json-value arg value)
                       :array (if (sequential? value) (mapv #(json-value arg %) value) value)
                       value))
    :else value))

(defn- encode [text]
  (str/replace (URLEncoder/encode ^String text "UTF-8") "+" "%20"))

(defn request-for
  "The HTTP request invoke sends for an operation and its parameters, as a map {:method :url :headers
  :timeout-ms}, and :body, the JSON text of the request body (the parameter :body), when the operation takes one;
  without sending it."
  [client op-key params]
  (let [op (operation! op-key)
        by-key (into {} (map (juxt :key identity)) (:params op))
        body-type (:body op)
        body (:body params)
        params (dissoc params :body)
        unknown (cond-> (vec (remove by-key (keys params)))
                  (and (some? body) (nil? body-type)) (conj :body))]
    (when (seq unknown)
      (throw (failure :invalid-argument (str (name op-key) " has no parameters " (vec unknown))
                      {:operation op-key :parameters (vec unknown)})))
    (doseq [p (:params op)]
      (when (and (:required p) (nil? (get params (:key p))))
        (throw (failure :invalid-argument (str (name op-key) " needs the parameter " (:key p))
                        {:operation op-key :parameter (:key p)}))))
    (when (and (:required body-type) (nil? body))
      (throw (failure :invalid-argument (str (name op-key) " needs the request body :body")
                      {:operation op-key :parameter :body})))
    (let [defaults {:lang (::language client) :image-aliases (::image-aliases client)}
          value (fn [p] (let [v (get params (:key p) ::none)] (if (= ::none v) (get defaults (:key p)) v)))
          path (reduce (fn [path p]
                         (str/replace path (str "{" (:name p) "}") (encode (param-text op-key p (value p)))))
                       (:path op)
                       (filter #(= :path (:in %)) (:params op)))
          query (into [] (for [p (:params op)
                               :when (= :query (:in p))
                               :let [v (value p)]
                               :when (some? v)]
                           (str (encode (:name p)) "=" (encode (param-text op-key p v)))))
          header-params (into {} (for [p (:params op)
                                       :when (= :header (:in p))
                                       :let [v (value p)]
                                       :when (some? v)]
                                   [(str/lower-case (:name p)) (param-text op-key p v)]))
          token (when-let [f (::token-fn client)] (f))]
      (cond-> {:method (:method op)
               :url (str (::base-url client) path (when (seq query) (str "?" (str/join "&" query))))
               :headers (cond-> (merge {"accept" accept "user-agent" (::user-agent client)} header-params)
                          token (assoc "authorization" (str "Bearer " token))
                          (some? body) (assoc "content-type" "application/json"))
               :timeout-ms (::timeout-ms client)}
        (some? body) (assoc :body (json/write-value-as-string (json-value (:type body-type) body)))))))

;; Answers

(defn- header-map [headers]
  (into {} (for [[k v] headers]
             [(str/lower-case (name k)) (if (sequential? v) (str/join ", " v) (str v))])))

(defn- parse-long* [text]
  (when text (try (Long/parseLong (str/trim text)) (catch NumberFormatException _ nil))))

(defn- retry-after [text]
  (when text
    (or (parse-long* text)
        (try (max 0 (.getSeconds (Duration/between (ZonedDateTime/now)
                                                   (ZonedDateTime/parse (str/trim text)
                                                                        DateTimeFormatter/RFC_1123_DATE_TIME))))
             (catch Exception _ nil)))))

(defn- answer-meta [status headers]
  {:status status
   :etag (get headers "etag")
   :schema (get headers "x-exponential-schema")
   :cache-tags (some->> (get headers "x-exponential-cache-tags")
                        (#(str/split % #"[,\s]+"))
                        (remove str/blank?)
                        vec)
   :request-id (get headers "x-request-id")
   :rate-limit-remaining (parse-long* (get headers "x-ratelimit-remaining"))
   :headers headers})

(defn response-meta
  "The headers of the answer a value came from: {:status :etag :schema (X-Exponential-Schema) :cache-tags
  :request-id :rate-limit-remaining :headers (every header, lower case names)}; nil for other values."
  [value]
  (::response (meta value)))

(defn schema-matches?
  "Whether the answer (its value, or its response-meta) follows the contract this client was generated from."
  [value-or-meta]
  (let [m (if (contains? value-or-meta :headers) value-or-meta (response-meta value-or-meta))]
    (= schema-hash (:schema m))))

(defn- read-json [text]
  (json/read-value text))

(defn- error-answer [op-key status headers body m]
  (let [problem (when (and (string? body) (not (str/blank? body)))
                  (try (let [parsed (read-json body)]
                         (when (and (map? parsed) (contains? parsed "code"))
                           (coerce "Problem" parsed)))
                       (catch Exception _ nil)))
        data {:operation op-key :status status :meta m :retry-after (retry-after (get headers "retry-after"))}]
    (if problem
      (failure :api (str (name op-key) ": " status " " (:code problem) " " (or (:detail problem) (:title problem)))
               (assoc data :problem problem))
      (failure :status (str (name op-key) ": the API answered " status) (assoc data :body body)))))

(defn invoke
  "Calls an operation of the contract: (invoke client :get-content {:content-id 57 :lang \"eng-GB\"}). The
  parameters are one map, keyed by the kebab-case keyword of each parameter (exponentialcms.contract/operations).
  Returns the answer as data with response-meta, or throws an ex-info (error-kind)."
  [client op-key params]
  (let [op (operation! op-key)
        request (request-for client op-key params)
        response (try ((::http-fn client) request)
                      (catch Exception e
                        (throw (failure :transport (str (name op-key) ": no answer: " (.getMessage e))
                                        {:operation op-key :url (:url request)} e))))
        status (:status response)
        headers (header-map (:headers response))
        m (answer-meta status headers)
        body (:body response)]
    (cond
      (some #{status} (:success op))
      (let [parsed (try (read-json body)
                        (catch Exception e
                          (throw (failure :decode (str (name op-key) ": the answer is not JSON")
                                          {:operation op-key :status status :meta m :body body} e))))
            value (coerce (:response op) parsed)]
        (if (instance? clojure.lang.IObj value)
          (vary-meta value assoc ::response m)
          value))

      (= 304 status)
      (throw (failure :not-modified (str (name op-key) ": not modified") {:operation op-key :status status :meta m}))

      :else (throw (error-answer op-key status headers body m)))))

(defn resolve-alias
  "The content at a URL alias of the site (GET /resolve): (resolve-alias client \"/About-us\"). The address is sent
  as urlAlias and as the deprecated path: current kernels take urlAlias, older ones require path. opts are the
  other parameters of :resolve-path (:lang, :image-aliases, :if-none-match)."
  ([client url-alias] (resolve-alias client url-alias {}))
  ([client url-alias opts]
   (invoke client :resolve-path (merge opts {:url-alias url-alias :path url-alias}))))

(defn pages
  "A lazy sequence of the pages of a list: f is called with the cursor, nil for the first page, then the
  :next-cursor of each page until it is nil.

    (pages #(api/list-children client 2 {:limit 50 :cursor %}))"
  [f]
  (letfn [(step [cursor]
            (lazy-seq
             (let [page (f cursor)]
               (cons page (when-let [next-cursor (:next-cursor page)]
                            (step next-cursor))))))]
    (step nil)))

(defn items
  "A lazy sequence of the items of every page (pages)."
  [f]
  (mapcat :items (pages f)))
