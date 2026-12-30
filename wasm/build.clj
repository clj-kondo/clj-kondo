(ns build
  (:require
   [babashka.fs :as fs]
   [babashka.process :as p]
   [clojure.string :as str]))

(def graalvm-home
  (or (System/getenv "GRAALVM_HOME")
      (throw (ex-info "Please set GRAALVM_HOME" {}))))

(defn graalvm-bin [program]
  (str (fs/path graalvm-home "bin" program)))

(def wasm-features
  ["--enable-bulk-memory" "--enable-bulk-memory-opt" "--enable-exception-handling"
   "--enable-extended-const" "--enable-gc" "--enable-multivalue"
   "--enable-mutable-globals" "--enable-nontrapping-float-to-int"
   "--enable-reference-types" "--enable-sign-ext" "--enable-simd" "--enable-tail-call"])

(when-not (fs/which "wasm-opt")
  (throw (ex-info "Please install Binaryen" {})))

(fs/delete-tree "wasm/target")
(run! fs/create-dirs ["wasm/target/classes" "wasm/target/image" "wasm/target/dist"])

(let [opts {:dir "wasm" :extra-env {"JAVA_HOME" graalvm-home
                                    "CLJ_KONDO_NATIVE" "true"}}
      classpath (-> (p/shell (assoc opts :out :string) "clojure" "-Spath") :out str/trim)]
  (p/shell opts (graalvm-bin "javac") "--add-modules" "org.graalvm.webimage.api"
           "-cp" classpath "-d" "target/classes" "java/clj_kondo/wasm/Bridge.java")
  (p/shell opts "clojure" "-M:compile" "-e"
           "(binding [*compile-path* \"target/classes\"] (compile 'clj-kondo.wasm.main))")
  (p/shell opts (graalvm-bin "native-image") "--tool:svm-wasm"
           "-cp" classpath "--add-modules=org.graalvm.webimage.api"
           "-H:+UnlockExperimentalVMOptions" "-H:WasmComments=NONE"
           "-o" "target/image/clj-kondo" "clj_kondo.wasm.main")
  ;; -Oz and --all-features produce an image that does not run
  (apply p/shell opts "wasm-opt" "-O1"
         "target/image/clj-kondo.js.wasm" "-o" "target/dist/clj-kondo.js.wasm"
         wasm-features))

(fs/copy "wasm/target/image/clj-kondo.js" "wasm/target/dist")
(fs/copy "wasm/index.html" "wasm/target/dist")
(println "Built wasm/target/dist")
