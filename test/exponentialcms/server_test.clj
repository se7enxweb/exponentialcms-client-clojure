(ns exponentialcms.server-test
  "The default HTTP client (hato on the JDK's HttpClient) against a local server of the JDK: no network."
  (:require [clojure.test :refer [deftest is]]
            [exponentialcms.api :as api]
            [exponentialcms.core :as exp])
  (:import (com.sun.net.httpserver HttpExchange HttpHandler HttpServer)
           (java.net InetSocketAddress)
           (java.nio.charset StandardCharsets)))

(defn- serve [handler]
  (let [server (HttpServer/create (InetSocketAddress. "127.0.0.1" 0) 0)]
    (.createContext server "/" (reify HttpHandler
                                 (handle [_ exchange] (handler exchange))))
    (.start server)
    server))

(defn- reply [^HttpExchange exchange status headers ^String body]
  (doseq [[k v] headers]
    (.add (.getResponseHeaders exchange) k v))
  (let [bytes (.getBytes body StandardCharsets/UTF_8)]
    (.sendResponseHeaders exchange status (if (zero? (alength bytes)) -1 (alength bytes)))
    (with-open [out (.getResponseBody exchange)]
      (.write out bytes))))

(deftest hato-sends-and-reads
  (let [seen (atom nil)
        server (serve (fn [^HttpExchange exchange]
                        (reset! seen {:uri (str (.getRequestURI exchange))
                                      :method (.getRequestMethod exchange)
                                      :body (slurp (.getRequestBody exchange))
                                      :content-type (.getFirst (.getRequestHeaders exchange) "Content-Type")
                                      :auth (.getFirst (.getRequestHeaders exchange) "Authorization")
                                      :if-none-match (.getFirst (.getRequestHeaders exchange) "If-None-Match")})
                        (cond
                          (some? (:if-none-match @seen)) (reply exchange 304 {"ETag" "\"v1\""} "")
                          (= "/api/content/v1/content/404" (.getPath (.getRequestURI exchange)))
                          (reply exchange 404 {"Content-Type" "application/problem+json"}
                                 "{\"type\":\"about:blank\",\"title\":\"Not Found\",\"status\":404,\"code\":\"not_found\"}")
                          :else (reply exchange 200 {"Content-Type" "application/json" "ETag" "\"v1\""}
                                       (slurp "test/fixtures/content.json")))))
        port (.getPort (.getAddress ^HttpServer server))
        client (exp/client (str "http://127.0.0.1:" port "/api/content/v1/") {:token "expk_t" :language "eng-GB"})]
    (try
      (let [content (api/get-content client 57)]
        (is (= "Hello" (:name content)))
        (is (= "\"v1\"" (:etag (exp/response-meta content))))
        (is (= "/api/content/v1/content/57?lang=eng-GB" (:uri @seen)))
        (is (= "Bearer expk_t" (:auth @seen)))
        (is (exp/not-modified? (try (api/get-content client 57 {:if-none-match "\"v1\""}) nil
                                    (catch clojure.lang.ExceptionInfo e e))))
        (is (exp/not-found? (try (api/get-content client 404) nil
                                 (catch clojure.lang.ExceptionInfo e e))))
        (api/editorial-location-move client 59 {:new-parent-node-id 2})
        (is (= "POST" (:method @seen)))
        (is (= "{\"newParentNodeId\":2}" (:body @seen)))
        (is (= "application/json" (:content-type @seen))))
      (finally
        (.stop ^HttpServer server 0)))))
