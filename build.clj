(ns build
  "Builds the jar and its pom: clojure -T:build jar. clojure -T:build install puts it in ~/.m2, clojure -T:build
  deploy sends it to Clojars (CLOJARS_USERNAME and CLOJARS_PASSWORD, the deploy token)."
  (:require [clojure.string :as str]
            [clojure.tools.build.api :as b]
            [deps-deploy.deps-deploy :as dd]))

(def lib 'earth.exponential/exponentialcms-client-clojure)
(def version (str/trim (slurp "VERSION")))
(def class-dir "target/classes")
(def jar-file (format "target/%s-%s.jar" (name lib) version))
(def pom-file (format "target/%s-%s.pom" (name lib) version))

(defn- pom-data []
  [[:description "The Clojure client of the Exponential CMS content REST API, generated from the kernel's headless contract (OpenAPI 3.1)."]
   [:url "https://github.com/se7enxweb/exponentialcms-client-clojure"]
   [:licenses
    [:license [:name "MIT"] [:url "https://spdx.org/licenses/MIT.html"]]
    [:license [:name "LGPL-2.1-or-later"] [:url "https://spdx.org/licenses/LGPL-2.1-or-later.html"]]
    [:license [:name "GPL-2.0-or-later"] [:url "https://spdx.org/licenses/GPL-2.0-or-later.html"]]]
   [:developers
    [:developer [:name "7x (se7enx.com)"] [:email "info@se7enx.com"] [:organization "7x"]
     [:organizationUrl "https://se7enx.com"]]]])

(defn clean [_]
  (b/delete {:path "target"}))

(defn jar
  "The jar target/exponentialcms-client-clojure-<version>.jar with the sources, the licenses and its pom."
  [_]
  (clean nil)
  (let [basis (b/create-basis {:project "deps.edn"})]
    (b/write-pom {:class-dir class-dir
                  :lib lib
                  :version version
                  :basis basis
                  :src-dirs ["src"]
                  :scm {:url "https://github.com/se7enxweb/exponentialcms-client-clojure"
                        :connection "scm:git:https://github.com/se7enxweb/exponentialcms-client-clojure.git"
                        :developerConnection "scm:git:ssh://git@github.com/se7enxweb/exponentialcms-client-clojure.git"
                        :tag (str "v" version)}
                  :pom-data (pom-data)})
    (b/copy-dir {:src-dirs ["src"] :target-dir class-dir})
    (b/copy-file {:src "LICENSING.md" :target (str class-dir "/META-INF/exponentialcms-client-clojure/LICENSING.md")})
    (doseq [license ["MIT" "LGPL-2.1-or-later" "GPL-2.0-or-later"]]
      (b/copy-file {:src (str "LICENSE-" license)
                    :target (str class-dir "/META-INF/exponentialcms-client-clojure/LICENSE-" license)}))
    (b/jar {:class-dir class-dir :jar-file jar-file})
    (b/copy-file {:src (b/pom-path {:lib lib :class-dir class-dir}) :target pom-file})
    (println "PASS" jar-file pom-file)))

(defn install
  "The jar in the local Maven repository (~/.m2)."
  [_]
  (jar nil)
  (b/install {:basis (b/create-basis {:project "deps.edn"}) :lib lib :version version
              :jar-file jar-file :class-dir class-dir}))

(defn deploy
  "The jar to Clojars (CLOJARS_USERNAME, CLOJARS_PASSWORD)."
  [_]
  (jar nil)
  (dd/deploy {:installer :remote
              :artifact (b/resolve-path jar-file)
              :pom-file (b/pom-path {:lib lib :class-dir class-dir})}))
