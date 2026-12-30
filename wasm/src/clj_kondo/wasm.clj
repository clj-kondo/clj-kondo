(ns clj-kondo.wasm
  {:no-doc true}
  (:require
   [cheshire.core :as json]
   [clj-kondo.core :as clj-kondo]
   [clojure.edn :as edn]))

(set! *warn-on-reflection* true)

(defn lint
  "Returns a JSON string with the findings and summary for code, or with an error.
  lang is clj, cljs, cljc or edn.
  config is a clj-kondo config as an EDN string."
  [code lang config]
  (json/generate-string
   (try
     (let [{:keys [findings summary]}
           (with-in-str code
             (clj-kondo/run! {:lint ["-"]
                              :lang (keyword lang)
                              :cache false
                              :repro true
                              :config (edn/read-string config)}))]
       {:findings (mapv #(select-keys % [:row :col :end-row :end-col :type :level :message])
                        findings)
        :summary (select-keys summary [:error :warning :info :duration])})
     (catch Throwable e
       {:error (str e)}))))
