(ns clj-kondo.wasm.expected
  "Writes the JVM findings without hooks, which test.js compares with the WebAssembly build."
  {:no-doc true}
  (:require
   [babashka.fs :as fs]
   [cheshire.core :as json]
   [clj-kondo.impl.core :as core-impl]
   [clj-kondo.impl.hooks :as hooks]
   [clj-kondo.wasm :as wasm]))

(defn -main [& _args]
  (let [files (->> ["src/clj_kondo" "parser" "corpus"]
                   (mapcat #(fs/glob % "**.{clj,cljs,cljc,edn}"))
                   (filter fs/regular-file?)
                   (map str)
                   sort)]
    (with-redefs [core-impl/config-dir (constantly nil)
                  hooks/hook-fn (constantly nil)]
      (spit "wasm/target/expected.json"
            (json/generate-string
             (for [file files
                   :let [lang (fs/extension file)]]
               {:file file
                :lang lang
                :result (json/parse-string (wasm/lint (slurp file) lang "{}"))}))))))
