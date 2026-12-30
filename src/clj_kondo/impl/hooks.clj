(ns clj-kondo.impl.hooks
  {:no-doc true}
  (:refer-clojure :exclude [select-keys macroexpand])
  (:require
   [clj-kondo.hooks-api :as api]
   [clj-kondo.impl.config :as config]
   [clj-kondo.impl.findings :as findings]
   [clj-kondo.impl.metadata :as meta]
   [clj-kondo.impl.utils :as utils :refer [select-keys some']]
   [clojure.java.io :as io]
   [clojure.pprint]
   [clojure.string :as str]
   [sci.core :as sci]
   [sci.ctx-store :as store]))

(set! *warn-on-reflection* true)

(defn time*
  "Evaluates expr and prints the time it took.  Returns the value of
  expr."
  [_ _ expr]
  `(let [start# (. System (nanoTime))
         ret# ~expr]
     (prn (str "Elapsed time: " (/ (double (- (. System (nanoTime)) start#)) 1000000.0) " msecs"))
     ret#))

(defn find-file-on-classpath ^java.io.File
  [base-path]
  (some (fn [cp-entry]
          (some (fn [ext]
                  (let [f (io/file cp-entry (str base-path "." ext))]
                    (when (.exists f) f)))
                ["clj_kondo" "clj" "cljc"]))
        (:classpath utils/*ctx*)))

#_(defmacro macroexpand [macro node]
    `(clj-kondo.hooks-api/-macroexpand (deref (var ~macro)) ~node))

(def ans (sci/create-ns 'clj-kondo.hooks-api nil))

(def api-ns
  {'keyword-node api/keyword-node
   'keyword-node? api/keyword-node?
   'string-node api/string-node
   'string-node? api/string-node?
   'token-node api/token-node
   'token-node? api/token-node?
   'quote-node api/quote-node
   'quote-node? api/quote-node?
   'vector-node api/vector-node
   'vector-node? api/vector-node?
   'map-node api/map-node
   'map-node? api/map-node?
   'list-node api/list-node
   'list-node? api/list-node?
   'sexpr api/sexpr
   'tag api/tag
   'reg-finding! api/reg-finding!
   'reg-keyword! api/reg-keyword!
   'coerce api/coerce
   'ns-analysis api/ns-analysis
   'generated-node? api/generated-node?
   'resolve api/resolve
   'env     api/env
   'set-node api/set-node
   'set-node? api/set-node?
   'node? api/node?
   'callstack api/callstack})

(defn pprint [& args]
  (binding [*out* @sci/out]
    (apply clojure.pprint/pprint args)))

(defn initial-ctx []
  (sci/init {:namespaces {'clojure.core {'time (with-meta time* {:sci/macro true})}
                          'clojure.pprint {'pprint pprint}
                          'clj-kondo.hooks-api api-ns}
             :classes {'java.io.Exception Exception
                       'java.lang.System System
                       ;; enable with-in-str:
                       'java.io.StringReader java.io.StringReader
                       'clojure.lang.LineNumberingPushbackReader clojure.lang.LineNumberingPushbackReader
                       ;; enable assert
                       'java.lang.AssertionError java.lang.AssertionError}
             :imports {'Exception 'java.io.Exception
                       'System java.lang.System}
             :load-fn (fn [{:keys [namespace]}]
                        (let [^String ns-str (namespace-munge (name namespace))
                              base-path (.replace ns-str "." "/")]
                          (if-let [f (find-file-on-classpath base-path)]
                            {:file (.getAbsolutePath f)
                             :source (slurp f)}
                            (binding [*out* *err*]
                              (println "WARNING: file" base-path "not found while loading hook")
                              nil))))}))
(def ^:private hook-resolve-cache
  (volatile! {}))

(defn reset-ctx! []
  (store/reset-ctx! (initial-ctx))
  (vreset! hook-resolve-cache {}))

(reset-ctx!)

(defn- file-sha256 [^java.io.File f]
  (with-open [in (java.io.FileInputStream. f)]
    (let [buf (byte-array 8192)
          md (java.security.MessageDigest/getInstance "SHA-256")]
      (loop []
        (let [n (.read in buf)]
          (when (pos? n)
            (.update md buf 0 n)
            (recur))))
      (utils/bytes->hex (.digest md)))))

(defn- hook-file-for-ns ^java.io.File [ns-str]
  (when ns-str
    (let [base-path (-> ns-str namespace-munge (str/replace "." "/"))]
      (find-file-on-classpath base-path))))

(defn- ns-stale?
  "Detect whether hook namespace `ns-str` differs from the one loaded into the
  SCI context, cached under `:ns-stamps` in `hook-resolve-cache`. First
  observation in this JVM: record the file and its content hash, return false
  (a fresh `require` is itself a load - no reload needed). Subsequent
  observations: reload when the content changed, or when the namespace now
  resolves to another file. The second case happens when two config dirs
  define a hook namespace of the same name: hook namespaces share one SCI
  context, so without a reload the `require` is a no-op and the first
  namespace stays. mtime alone is unreliable for the content case, because
  generated hook files can be rewritten within the same filesystem mtime tick
  (millisecond on ext4)."
  [ns-str ^java.io.File f]
  (when (and f (.exists f))
    (let [path (.getAbsolutePath f)
          prev (get-in @hook-resolve-cache [:ns-stamps ns-str])
          h (file-sha256 f)]
      (cond
        (nil? prev)
        (do (vswap! hook-resolve-cache assoc-in [:ns-stamps ns-str]
                    {:path path :hash h})
            false)
        (and (= path (:path prev))
             (= h (:hash prev)))
        false
        :else
        (do (vswap! hook-resolve-cache assoc-in [:ns-stamps ns-str]
                    {:path path :hash h})
            true)))))

(defn- hook-needs-reload? [ns-str]
  (or api/*reload*
      (ns-stale? ns-str (hook-file-for-ns ns-str))))

(defn walk
  [inner outer form]
  (cond
    (instance? clj_kondo.impl.rewrite_clj.node.protocols.Node form)
    (outer (utils/update-some form :children #(mapv inner %)))
    :else (outer form)))

(defn prewalk
  [f form]
  (walk (partial prewalk f) identity (f form)))

(def ^:private gen-ns-prefix "clj-kondo.gen-macros.")

(defn- unprefix-gen-token
  "If `node` is a token holding a symbol whose namespace is one of our
  generated `clj-kondo.gen-macros.<orig>` namespaces, rewrite it back to
  `<orig>/<name>`. Syntax-quote in the gen file auto-qualifies bare
  symbols to the gen namespace; without this rewrite, recursive macro
  calls in the expansion would point at the gen ns and miss the
  macroexpand hook (which is keyed by the original source ns)."
  [node]
  (if (and (instance? clj_kondo.impl.rewrite_clj.node.token.TokenNode node)
           (let [v (:value node)]
             (and (symbol? v)
                  (when-let [n (namespace v)]
                    (str/starts-with? n gen-ns-prefix)))))
    (let [v (:value node)
          v' (with-meta (symbol (subs (namespace v) (count gen-ns-prefix))
                                (name v))
               (meta v))]
      (with-meta (assoc node :value v' :string-value (str v'))
        (meta node)))
    node))

(defn- earlier-hook-output?
  "True for a node an earlier hook expansion generated: annotate sets
  :derived-location only on hook output."
  [node]
  (:derived-location (meta node)))

(defn annotate
  {:no-doc true}
  [node original-meta]
  (let [!!last-meta (volatile! (assoc original-meta :derived-location true))]
    (prewalk (fn [node]
               (let [node (unprefix-gen-token node)]
                 (cond
                   (and (instance? clj_kondo.impl.rewrite_clj.node.seq.SeqNode node)
                        (identical? :list (utils/tag node)))
                   (if-let [m (meta node)]
                     (if-let [m (not-empty (select-keys m [:row :end-row :col :end-col]))]
                       (do (vreset! !!last-meta (assoc m :derived-location true))
                           (cond-> node
                             (earlier-hook-output? node) utils/mark-generate))
                       (-> (with-meta node
                             (merge @!!last-meta (meta node)))
                           utils/mark-generate))
                     (->
                      (with-meta node
                        @!!last-meta)
                      utils/mark-generate))
                   (instance? clj_kondo.impl.rewrite_clj.node.protocols.Node node)
                   (let [m (meta node)]
                     (if (:row m)
                       (cond-> node
                         (earlier-hook-output? node) utils/mark-generate)
                       (-> (with-meta node
                             (merge @!!last-meta m))
                           utils/mark-generate)))
                   :else node)))
             node)))

(defn macroexpand [macro node bindings]
  (let [call (api/sexpr node)
        args (rest call)
        res (apply macro call (cond-> bindings
                                (identical? :cljs (:lang utils/*ctx*))
                                (assoc :ns (select-keys (:ns utils/*ctx*) [:name]))) args)
        coerced (api/coerce res)
        annotated (annotate coerced (meta node))
        lifted (meta/lift-meta-content2 utils/*ctx* annotated)]
    lifted))

(defn- hook-fn*
  [ctx config ns-sym var-sym]
  (let [sym (symbol (str ns-sym)
                    (str var-sym))
        hook-cfg (:hooks config)
        filename (:filename ctx)]
    (when hook-cfg
      (if-let [x (or (get-in hook-cfg [:analyze-call sym])
                      (some' (fn [group-sym]
                               (get-in hook-cfg [:analyze-call (symbol (str group-sym)
                                                                       (str var-sym))]))
                             (config/ns-groups-eduction ctx config ns-sym filename)))]
        (sci/binding [sci/out *out*
                      sci/err *err*]
          (binding [utils/*ctx* ctx]
            (let [code (if (string? x)
                         (when (:allow-string-hooks ctx)
                           x)
                         (let [ns (namespace x)
                               reload? (hook-needs-reload? ns)]
                           (format "%s(require '%s %s)\n%s"
                                   (if reload?
                                     (format "(when (find-ns '%s) (remove-ns '%s))\n" ns ns)
                                     "")
                                   ns
                                   (if reload? :reload "")
                                   x)))]
              (sci/eval-string* (store/get-ctx) code))))
        (when-let [x (or (get-in hook-cfg [:macroexpand sym])
                          (some' (fn [group-sym]
                                   (get-in hook-cfg [:macroexpand (symbol (str group-sym)
                                                                          (str var-sym))]))
                                 (config/ns-groups-eduction ctx config ns-sym filename)))]
          (sci/binding [sci/out *out*
                        sci/err *err*]
            (binding [utils/*ctx* ctx]
              (let [code (if (string? x)
                           (when (:allow-string-hooks ctx)
                             x)
                           (let [ns (namespace x)
                                 reload? (hook-needs-reload? ns)]
                             (format "%s(require '%s %s)\n(var %s)"
                                     (if reload?
                                       (format "(when (find-ns '%s) (remove-ns '%s))\n" ns ns)
                                       "")
                                     ns
                                     (if reload? :reload "")
                                     x)))
                    the-var (sci/eval-string* (store/get-ctx) code)]
                (when (and the-var (not (string? x)) (not (:macro (meta the-var))))
                  (binding [*out* *err*]
                    (println (str "WARNING: macroexpand hook " x " is not a macro"))))
                (when-let [macro (if (var? the-var) @the-var the-var)]
                  ;; Bind SCI's *ns* to the macro's own ns during expansion
                  ;; so `resolve` inside the macro body sees that ns's
                  ;; aliases (e.g. the gen-macros self-alias), instead of
                  ;; resolving in `user`.
                  ;; NB: `var?` is false for sci.lang.Var, so read :ns
                  ;; from the meta directly (nil for string hooks).
                  (let [macro-ns (:ns (meta the-var))]
                    (fn [{:keys [node]}]
                      {:node (if macro-ns
                               (sci/binding [sci/ns macro-ns]
                                 (macroexpand macro node
                                              (:bindings utils/*ctx*)))
                               (macroexpand macro node
                                            (:bindings utils/*ctx*)))})))))))))))

(def ^:private hook-not-found (Object.))

(defn hook-fn
  ([ctx config ns-sym var-sym]
   (hook-fn ctx config ns-sym var-sym nil))
  ([ctx config ns-sym var-sym expr-meta]
   (try
     (let [hooks-cfg (:hooks config)
           ;; invalidate hook lookups when hooks config changes, but keep the
           ;; per-namespace stamps so we don't re-hash on every config reload
           _ (vswap! hook-resolve-cache
                     (fn [cv]
                       (if (identical? hooks-cfg (:hooks-cfg cv))
                         cv
                         {:hooks-cfg hooks-cfg
                          :ns-stamps (:ns-stamps cv)})))
           k [ns-sym var-sym]
           v (get @hook-resolve-cache k hook-not-found)]
       (if (identical? v hook-not-found)
         (let [ret (hook-fn* ctx config ns-sym var-sym)]
           (vswap! hook-resolve-cache assoc k ret)
           ret)
         v))
     (catch Exception e
       (let [msg (str "Error while loading hook for "
                      ns-sym "/" var-sym ": " (.getMessage e))]
         (when (= "true" (System/getenv "CLJ_KONDO_DEV"))
           (binding [*out* *err*]
             (println e)))
         (findings/reg-finding!
          ctx
          (assoc (select-keys expr-meta [:row :col :end-row :end-col])
                 :filename (:filename ctx)
                 :type :hook
                 :level :error
                 :message msg)))
       nil))))

(defn call-hook
  "Returns the result of calling hook-fn with opts.
  SCI output goes to *out* and *err*."
  [hook-fn opts]
  (sci/binding [sci/out *out*
                sci/err *err*
                sci/file (:filename opts)]
    (hook-fn opts)))
