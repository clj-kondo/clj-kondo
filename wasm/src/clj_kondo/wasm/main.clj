(ns clj-kondo.wasm.main
  {:no-doc true}
  (:require
   [aaaa-this-has-to-be-first.because-patches]
   [clj-kondo.wasm :as wasm])
  (:import
   [clj_kondo.wasm Bridge])
  (:gen-class))

(set! *warn-on-reflection* true)

(defn -main [& _args]
  (Bridge/export wasm/lint))
