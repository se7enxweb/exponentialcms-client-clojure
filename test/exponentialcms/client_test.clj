(ns exponentialcms.client-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [exponentialcms.api :as api]
            [exponentialcms.contract :as contract]
            [exponentialcms.core :as exp]))

(def base "https://www.example.com/api/content/v1")

(defn- fixture [name]
  (slurp (str "test/fixtures/" name ".json")))

(defn- stub
  "A client whose requests land in the atom sent and get the answer of respond (a map or a function of the request)."
  ([respond] (stub respond {}))
  ([respond options]
   (let [sent (atom [])]
     [(exp/client base (assoc options :http-fn (fn [request]
                                                 (swap! sent conj request)
                                                 (if (fn? respond) (respond request) respond))))
      sent])))

(defn- ok [body & {:as headers}]
  {:status 200 :headers (merge {"Content-Type" "application/json"} headers) :body body})

(defn- thrown [f]
  (try (f) nil (catch clojure.lang.ExceptionInfo e e)))

(deftest every-operation-has-a-function
  (doseq [op-key (keys contract/operations)]
    (is (fn? @(ns-resolve 'exponentialcms.api (symbol (name op-key)))) (str op-key))))

(deftest the-version-is-the-one-of-VERSION
  (is (= (str/trim (slurp "VERSION")) exp/version))
  (is (= contract/schema-hash exp/schema-hash))
  (is (re-matches #"[0-9a-f]{12}" exp/schema-hash)))

(deftest get-content-builds-the-request-and-coerces-the-answer
  (let [[client sent] (stub (ok (fixture "content") "ETag" "\"abc\"" "X-Exponential-Schema" contract/schema-hash
                                "X-Exponential-Cache-Tags" "c57, l59" "X-RateLimit-Remaining" "99"
                                "X-Request-Id" "r-1")
                            {:language "eng-GB" :token "expk_secret" :image-aliases ["small" "large"]})
        content (api/get-content client 57)
        request (first @sent)]
    (is (= :get (:method request)))
    (is (= (str base "/content/57?lang=eng-GB&imageAliases=small%2Clarge") (:url request)))
    (is (= "Bearer expk_secret" (get-in request [:headers "authorization"])))
    (is (= "application/json, application/problem+json" (get-in request [:headers "accept"])))
    (is (str/starts-with? (get-in request [:headers "user-agent"]) "exponentialcms-client-clojure/"))
    (is (= 30000 (:timeout-ms request)))
    (testing "the properties of the contract become kebab-case keywords"
      (is (= 57 (:id content)))
      (is (= "9b47a1c2" (:remote-id content)))
      (is (= "article" (:class-identifier content)))
      (is (= 59 (get-in content [:location :id])))
      (is (= "/1/2/59/" (get-in content [:location :path-string])))
      (is (false? (get-in content [:location :hidden]))))
    (testing "the fields stay keyed by their attribute identifiers"
      (is (= "Hello" (get-in content [:fields "title"])))
      (is (= "image/jpeg" (get-in content [:fields "image" "mimeType"])))
      (is (nil? (exp/field content "empty" "Image")))
      (is (nil? (exp/field content "missing"))))
    (testing "field reads a field as a type of the contract"
      (let [image (exp/field content :image "Image")]
        (is (= "image/jpeg" (:mime-type image)))
        (is (= {:x 50 :y 40} (:focal-point image)))
        (is (= "large" (:alias (first (:variations image))))))
      (is (= "Hi" (:text (exp/field content "intro" "RichText"))))
      (is (= [62] (map :main-location-id (exp/field content "related" [:array [:ref "ContentReference"]])))))
    (testing "coerce leaves coerced values as they are"
      (is (= (exp/field content "image" "Image") (exp/coerce "Image" (exp/field content "image" "Image")))))
    (testing "the headers are the metadata of the answer"
      (let [m (exp/response-meta content)]
        (is (= 200 (:status m)))
        (is (= "\"abc\"" (:etag m)))
        (is (= ["c57" "l59"] (:cache-tags m)))
        (is (= 99 (:rate-limit-remaining m)))
        (is (= "r-1" (:request-id m)))
        (is (exp/schema-matches? content))
        (is (exp/schema-matches? m))))
    (testing "dates parse to OffsetDateTime"
      (is (= 2026 (.getYear ^java.time.OffsetDateTime (exp/parse-date-time (:published content))))))
    (testing "printing the client never shows the token"
      (is (not (str/includes? (pr-str client) "expk_secret"))))))

(deftest options-of-the-request-win-over-the-client
  (let [[client sent] (stub (ok (fixture "page")) {:language "eng-GB" :image-aliases "small"})]
    (api/list-children client 2 {:lang "ger-DE" :image-aliases nil :limit 10 :sort :class-identifier :order :desc
                                 :class ["article" "folder"] :cursor nil})
    (is (= (str base "/locations/2/children?lang=ger-DE&limit=10&sort=CLASS_IDENTIFIER&order=DESC&class=article%2Cfolder")
           (:url (first @sent))))))

(deftest required-query-parameters-and-encoding
  (let [[client sent] (stub (ok (fixture "content")))]
    (exp/resolve-alias client "/news/hello world")
    (api/get-content-by-remote-id client "a/b c")
    (is (= (str base "/resolve?urlAlias=%2Fnews%2Fhello%20world&path=%2Fnews%2Fhello%20world") (:url (first @sent))))
    (is (= (str base "/content/remote/a%2Fb%20c") (:url (second @sent))))))

(deftest a-write-sends-its-method-and-the-json-body
  (let [[client sent] (stub (ok "{\"status\":\"DONE\",\"contentId\":57,\"nodeId\":59,\"version\":null}"))
        moved (api/editorial-location-move client 59 {:new-parent-node-id 2})
        request (first @sent)]
    (is (= :post (:method request)))
    (is (= (str base "/editorial/locations/59/move") (:url request)))
    (is (= "application/json" (get-in request [:headers "content-type"])))
    (is (= "{\"newParentNodeId\":2}" (:body request)))
    (is (= 59 (:node-id moved)))
    (is (= "DONE" (:status moved)))))

(deftest a-request-without-a-body-sends-none
  (let [[client sent] (stub (ok "{\"items\":[]}"))]
    (api/access-check client ["content/read" "content/edit"])
    (is (= (str base "/access/check?functions=content%2Fread%2Ccontent%2Fedit") (:url (first @sent))))
    (is (not (contains? (first @sent) :body)))
    (is (nil? (get-in (first @sent) [:headers "content-type"])))
    (is (= :invalid-argument (exp/error-kind (thrown #(api/editorial-location-move client 59 nil)))))))

(deftest a-refused-write-is-a-problem
  (let [problem "{\"type\":\"about:blank\",\"title\":\"Forbidden\",\"status\":403,\"detail\":\"No\",\"code\":\"forbidden\",\"requestId\":\"r-3\"}"
        [client] (stub {:status 403 :headers {"content-type" "application/problem+json"} :body problem})
        e (thrown #(api/editorial-location-move client 59 {:new-parent-node-id 2}))]
    (is (= :api (exp/error-kind e)))
    (is (= "forbidden" (get-in (ex-data e) [:problem :code])))
    (is (= "r-3" (get-in (ex-data e) [:problem :request-id])))
    (is (= 403 (:status (ex-data e))))))

(deftest if-none-match-and-304
  (let [[client sent] (stub {:status 304 :headers {"etag" "\"abc\""} :body ""})
        e (thrown #(api/get-content client 57 {:if-none-match "\"abc\""}))]
    (is (= "\"abc\"" (get-in (first @sent) [:headers "if-none-match"])))
    (is (exp/not-modified? e))
    (is (= :not-modified (exp/error-kind e)))
    (is (= "\"abc\"" (get-in (ex-data e) [:meta :etag])))))

(deftest problems-of-the-api
  (let [problem "{\"type\":\"about:blank\",\"title\":\"Not Found\",\"status\":404,\"detail\":\"No content 9\",\"code\":\"not_found\",\"requestId\":\"r-9\"}"
        [client] (stub {:status 404 :headers {"content-type" "application/problem+json"} :body problem})
        e (thrown #(api/get-content client 9))]
    (is (= :api (exp/error-kind e)))
    (is (exp/not-found? e))
    (is (not (exp/rate-limited? e)))
    (is (= "r-9" (get-in (ex-data e) [:problem :request-id])))
    (is (= 404 (:status (ex-data e))))
    (is (= :get-content (:operation (ex-data e))))))

(deftest rate-limited-with-retry-after
  (let [[client] (stub {:status 429 :headers {"retry-after" "7"}
                        :body "{\"type\":\"about:blank\",\"title\":\"Too Many Requests\",\"status\":429,\"code\":\"rate_limited\"}"})
        e (thrown #(api/search client "news"))]
    (is (exp/rate-limited? e))
    (is (= 7 (:retry-after (ex-data e))))))

(deftest other-failures
  (testing "a status without a problem"
    (let [[client] (stub {:status 502 :headers {} :body "<html>bad gateway</html>"})
          e (thrown #(api/get-version client))]
      (is (= :status (exp/error-kind e)))
      (is (= 502 (:status (ex-data e))))))
  (testing "an answer that is not JSON"
    (let [[client] (stub (ok "not json"))]
      (is (= :decode (exp/error-kind (thrown #(api/get-version client)))))))
  (testing "no answer"
    (let [[client] (stub (fn [_] (throw (java.io.IOException. "connection refused"))))
          e (thrown #(api/get-version client))]
      (is (= :transport (exp/error-kind e)))
      (is (instance? java.io.IOException (ex-cause e))))))

(deftest invalid-arguments
  (let [[client sent] (stub (ok (fixture "content")))]
    (is (= :invalid-argument (exp/error-kind (thrown #(api/get-content client "57")))))
    (is (= :invalid-argument (exp/error-kind (thrown #(api/get-content client nil)))))
    (is (= :invalid-argument (exp/error-kind (thrown #(api/get-content client 57 {:limt 10})))))
    (is (= :invalid-argument (exp/error-kind (thrown #(api/list-children client 2 {:sort :sideways})))))
    (is (= :invalid-argument (exp/error-kind (thrown #(exp/invoke client :no-such-operation {})))))
    (is (= :invalid-argument (exp/error-kind (thrown #(exp/client "ftp://example.com")))))
    (is (empty? @sent))))

(deftest the-operation-table-is-data
  (let [[client sent] (stub (ok (fixture "version")))
        version (exp/invoke client :get-version {})]
    (is (= "/version" (get-in contract/operations [:get-version :path])))
    (is (= (str base "/version") (:url (first @sent))))
    (is (= "5070c75d4671" (get-in version [:graphql :schema-hash])))
    (is (= "https://www.example.com/api/graphql/schema.graphql" (get-in version [:graphql :sdl-url])))
    (is (= [1] (:api-versions version)))
    (is (= (:url (exp/request-for client :get-version {})) (:url (first @sent))))))

(deftest token-fn-and-pages
  (let [calls (atom 0)
        page-1 "{\"items\":[{\"id\":1}],\"total\":2,\"limit\":1,\"offset\":0,\"nextCursor\":\"c2\",\"links\":{\"self\":\"s\",\"next\":\"n\",\"prev\":null}}"
        page-2 "{\"items\":[{\"id\":2}],\"total\":2,\"limit\":1,\"offset\":1,\"nextCursor\":null,\"links\":{\"self\":\"s\",\"next\":null,\"prev\":\"p\"}}"
        [client sent] (stub (fn [request] (ok (if (str/includes? (:url request) "cursor=c2") page-2 page-1)))
                            {:token-fn #(str "t" (swap! calls inc))})
        ids (map :id (exp/items #(api/list-children client 2 {:limit 1 :cursor %})))]
    (is (= [1 2] ids))
    (is (= ["Bearer t1" "Bearer t2"] (map #(get-in % [:headers "authorization"]) @sent)))
    (is (= 2 (count (exp/pages #(api/search client "x" {:cursor %})))))))
