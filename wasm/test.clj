(ns test
  (:require
   [babashka.process :as p]))

(p/shell "clojure" "-Sdeps" "{:aliases {:wasm {:extra-paths [\"wasm/src\" \"wasm/test\"]}}}"
         "-M:clojure-1.11.4:wasm" "-m" "clj-kondo.wasm.expected")
(p/shell "node" "--experimental-wasm-exnref" "wasm/test/test.js")
