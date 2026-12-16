;; Lists the content below a location, page by page:
;;   clojure -M examples/children.clj https://www.example.com/api/content/v1 2 eng-GB
;; EXPONENTIAL_API_KEY, when set, is sent as the bearer token.
(ns children
  (:require [exponentialcms.api :as api]
            [exponentialcms.core :as exp]))

(defn run [base-url location-id language]
  (let [client (exp/client base-url {:language language :token (System/getenv "EXPONENTIAL_API_KEY")})]
    (doseq [item (exp/items #(api/list-children client location-id {:limit 25 :sort :published :order :desc :cursor %}))]
      (println (:id item) (:name item) (str "(" (:class-identifier item) ")"))
      (when-let [image (exp/field item "image" "Image")]
        (println "  image" (:url image))))))

(when-let [[base-url location-id language] (seq *command-line-args*)]
  (try
    (run base-url (Long/parseLong location-id) language)
    (catch clojure.lang.ExceptionInfo e
      (binding [*out* *err*]
        (println (ex-message e) (pr-str (select-keys (ex-data e) [:exponentialcms/error :status :problem]))))
      (System/exit 1))))
