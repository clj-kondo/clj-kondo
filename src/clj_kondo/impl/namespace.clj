(ns clj-kondo.impl.namespace
  {:no-doc true}
  (:refer-clojure :exclude [ns-name get-in])
  (:require
   [clj-kondo.impl.analysis :as analysis]
   [clj-kondo.impl.analysis.java :as java]
   [clj-kondo.impl.config :as config]
   [clj-kondo.impl.findings :as findings]
   [clj-kondo.impl.utils :as utils
    :refer [deep-merge export-ns-sym linter-disabled? node->line ns-lang one-of get-in]]
   [clj-kondo.impl.var-info :as var-info]
   [clojure.string :as str])
  (:import
   [java.util StringTokenizer]))

(set! *warn-on-reflection* true)

(defn lint-duplicate-requires!
  ([ctx namespaces] (lint-duplicate-requires! ctx #{} namespaces))
  ([ctx init namespaces]
   (reduce (fn [required ns]
             (if (contains? required ns)
               (do
                 (findings/reg-finding!
                  ctx
                  (-> (node->line (:filename ctx)
                                  ns
                                  :duplicate-require
                                  (str "duplicate require of " ns))
                      (assoc :duplicate-ns (export-ns-sym ns))))
                 required)
               (conj required ns)))
           (set init)
           namespaces)
   nil))

(defn lint-conflicting-aliases! [ctx namespaces]
  (let [config (:config ctx)
        level (-> config :linters :conflicting-alias :level)]
    (when-not (identical? :off level)
      (loop [aliases #{}
             ns-maps (filter :as namespaces)]
        (let [{:keys [ns as]} (first ns-maps)]
          (when (contains? aliases as)
            (findings/reg-finding!
             ctx
             (node->line (:filename ctx)
                         as
                         :conflicting-alias
                         (str "Conflicting alias for " ns))))
          (when (next ns-maps)
            (recur (conj aliases as)
                   (rest ns-maps))))))))

(defn lint-unsorted-required-namespaces!
  ([ctx namespaces]
   (lint-unsorted-required-namespaces! ctx namespaces :unsorted-required-namespaces))
  ([ctx namespaces linter]
   (let [config (:config ctx)
         level (-> config :linters linter :level)
         sort-option (-> config :linters linter :sort)]
     (when-not (identical? :off level)
       (loop [last-processed-ns nil
              ns-list namespaces]
         (when ns-list
           (let [ns (first ns-list)
                 m (meta ns)
                 raw-ns (:raw-name m)
                 prefix (:prefix m)
                 raw-ns (cond prefix
                              (str prefix "." ns)
                              raw-ns (if (string? raw-ns)
                                       (pr-str raw-ns)
                                       (str raw-ns))
                              :else (str ns))
                 branch (:branch m)
                 raw-ns (case sort-option
                          :case-sensitive raw-ns
                          (str/lower-case raw-ns))]
             (cond branch
                   (recur last-processed-ns (next ns-list))
                   (pos? (compare last-processed-ns raw-ns))
                   (findings/reg-finding!
                    ctx
                    (node->line (:filename ctx)
                                ns
                                linter
                                (str "Unsorted " (case linter
                                                   :unsorted-required-namespaces
                                                   "namespace: "
                                                   :unsorted-imports
                                                   "import: ") ns)))
                   :else (recur raw-ns
                                (next ns-list))))))))))

(defn lint-unknown-clauses
  [ctx clauses]
  (let [config (:config ctx)
        level (-> config :linters :unknown-ns-option :level)]
    (when-not (identical? :off level)
      (doseq [clause clauses]
        (findings/reg-finding!
         ctx
         (node->line (:filename ctx)
                     clause
                     :unknown-ns-option
                     (str "Unknown ns option: " clause)))))))

(defn reg-namespace!
  "Registers namespace. Deep-merges with already registered namespaces
  with the same name. Returns updated namespace.

  When a full `(ns ...)` form re-declares a namespace that was previously
  registered via another `(ns ...)` form in a different file, the
  var-tracking state is reset so :redefined-var does not fire cross-file.
  `(in-ns ...)` continuations are treated as temporary state that a
  subsequent `(ns ...)` form leaves intact, so multi-file namespaces such
  as clojure.core (core.clj + core_deftype.clj + ... via in-ns) are not
  affected, even when files are processed in non-topological order. The
  synthetic `(ns user)` that analyze-expressions bootstraps every file
  with does not count either. See #2818."
  [{:keys [base-lang lang namespaces]} ns]
  (let [{ns-name :name new-filename :filename ns-type :type} ns
        path [base-lang lang ns-name]]
    (get-in (swap! namespaces update-in path
                   (fn [prev]
                     (let [prev (if (and prev
                                         (identical? :ns ns-type)
                                         (identical? :ns (:type prev))
                                         (not (:synthetic-init ns))
                                         (not (:synthetic-init prev))
                                         (:filename prev)
                                         (not= (:filename prev) new-filename))
                                  (-> prev
                                      (assoc :vars nil)
                                      (dissoc :var-counts))
                                  prev)]
                       (deep-merge prev ns))))
            path)))

(defn- var-classfile
  [{:keys [defined-by->lint-as fixed-arities ns name]}]
  (cond
    (one-of defined-by->lint-as [clojure.core/defn
                                 clojure.core/defn-
                                 clojure.core/definline
                                 clojure.core/defmacro])
    (-> name clojure.core/name str/lower-case)

    (and (one-of defined-by->lint-as
                 [clojure.core/defrecord
                  clojure.core/defprotocol
                  clojure.core/definterface
                  clojure.core/deftype])
         (not fixed-arities))
    (str (-> ns clojure.core/name str/lower-case)
         "/"
         (->> name clojure.core/name str/lower-case))))

(defn reg-temp-var!
  "Registers `var-sym` in `ns-sym` as a temporary var so it resolves before
  its def is registered.
  Leaves a var that is already registered alone."
  [{:keys [base-lang namespaces] :as ctx} ns-sym var-sym]
  (when-not (:skip-reg-var ctx)
    (let [path [base-lang (ns-lang ctx) ns-sym :vars]]
      (when-not (contains? (get-in @namespaces path) var-sym)
        (swap! namespaces update-in path
               (fn [vars]
                 (if (contains? vars var-sym)
                   vars
                   (assoc vars var-sym {:ns ns-sym :name var-sym :temp true}))))))))

(defn reg-var!
  ([ctx ns-sym var-sym expr]
   (reg-var! ctx ns-sym var-sym expr nil))
  ([{:keys [base-lang lang filename namespaces top-level? top-ns] :as ctx}
    ns-sym var-sym expr metadata]
   (let [m (meta expr)
         expr-row (:row m)
         expr-col (:col m)
         expr-end-row (:end-row m)
         expr-end-col (:end-col m)
         metadata (assoc metadata
                         :ns ns-sym
                         :name var-sym
                         :name-row (or (:name-row metadata) (:row metadata))
                         :name-col (or (:name-col metadata) (:col metadata))
                         :name-end-row (or (:name-end-row metadata) (:end-row metadata))
                         :name-end-col (or (:name-end-col metadata) (:end-col metadata))
                         :row expr-row
                         :col expr-col
                         :end-row expr-end-row
                         :end-col expr-end-col
                         :derived-location (:derived-location m))
         metadata (cond-> metadata
                    (:in-comment ctx) (assoc :in-comment true))
         path [base-lang (ns-lang ctx) ns-sym]
         temp? (:temp metadata)
         config (:config ctx)]
     (when (and (:analysis ctx)
                (not temp?))
       (analysis/reg-var! ctx filename expr-row expr-col
                          ns-sym var-sym
                          metadata))
     (when (and var-sym
                (or (str/starts-with? var-sym ".")
                    (str/ends-with? var-sym "."))
                (not= '.. var-sym)
                (not (one-of ns-sym [cljs.core clojure.core])))
       (findings/reg-finding! ctx (node->line
                                   filename (let [thing (if (meta var-sym) var-sym expr)]
                                              thing)
                                   :syntax
                                   (str "Symbols starting or ending with dot (.) are reserved by Clojure: " var-sym) )))
     (when-not (:skip-reg-var ctx)
       (let [;; don't use reg-finding! in swap since contention can cause it to fire multiple times
             [old-namespaces _]
             (swap-vals! namespaces update-in path
                         (fn [ns]
                           (let [curr-var-count (or (get (:var-counts ns) var-sym) 0)
                                 vars (:vars ns)
                                 prev-var (get vars var-sym)
                                 ns (get-in @namespaces path)
                                 classfiles (:classfiles ns)
                                 classfile (var-classfile metadata)
                                 hard-def? (and (not temp?)
                                                (not (:declared metadata))
                                                (not (:in-comment metadata)))
                                 redefined (and prev-var
                                                (not (:declared metadata))
                                                (or (:redefined prev-var)
                                                    (and (not (:temp prev-var))
                                                         (not (:declared prev-var)))))]
                             (-> ns
                                 (update :vars assoc
                                         var-sym
                                         ;; a comment form def doesn't overwrite a real def
                                         ;; but is kept under :comment-def for usages in comment forms
                                         (cond->
                                          (if (and (:in-comment metadata)
                                                  prev-var
                                                  (not (:in-comment prev-var))
                                                  (not (:temp prev-var)))
                                           (assoc prev-var :comment-def metadata)
                                           (let [new-var (assoc
                                                          (merge metadata (select-keys
                                                                           prev-var
                                                                           [:row :col :end-row :end-col]))
                                                          :top-ns top-ns)]
                                             (cond (:in-comment metadata) new-var
                                                   (:in-comment prev-var)
                                                   (assoc new-var :comment-def (dissoc prev-var :comment-def))
                                                   (:comment-def prev-var)
                                                   (assoc new-var :comment-def (:comment-def prev-var))
                                                   :else new-var)))
                                           redefined (assoc :redefined true)))
                                 (assoc :classfiles
                                        (if classfile
                                          (update classfiles classfile (fnil conj []) var-sym)
                                          classfiles))
                                 (update :var-counts assoc var-sym
                                         (if hard-def? (inc curr-var-count) curr-var-count))))))
             ns (get-in old-namespaces path)
             vars (:vars ns)
             prev-var (get vars var-sym)]
         (when-not (and temp? (not prev-var))
           (let [curr-var-count (or (get (:var-counts ns) var-sym) 0)
                 prev-declared? (:declared prev-var)
                 classfiles (:classfiles ns)
                 classfile (var-classfile metadata)
                 hard-def? (and (not (:declared metadata))
                                (not (:in-comment metadata)))]
             (when (identical? :clj lang)
               (when-let [clashing-vars (->> (get classfiles classfile)
                                             (remove #{var-sym})
                                             (seq))]
                 (findings/reg-finding!
                  ctx
                  (node->line filename
                              expr
                              :var-same-name-except-case
                              (str "Var name " var-sym " differs only in case from: " (str/join ", " clashing-vars))))))
             ;; declare is idempotent
             ;; (prn (:callstack ctx))
             (when (and top-level? hard-def?)
               (when-not (= 'clojure.core/definterface (:defined-by metadata))
                 (let [finding (fn [redefined-ns]
                                 (node->line filename
                                             expr
                                             :redefined-var
                                             (if (= ns-sym redefined-ns)
                                               (str "redefined var #'" redefined-ns "/" var-sym)
                                               (str var-sym " already refers to #'" redefined-ns "/" var-sym))))]
                   (if-let [redefined-ns
                            (or (when-let [meta-v prev-var]
                                  (when-not (or
                                             (:temp meta-v)
                                             prev-declared?)
                                    ns-sym))
                                (when-let [qv (get (:referred-vars ns) var-sym)]
                                  (when-not (:cljs-macro-self-require qv)
                                    (:ns qv))))]
                     (when (or (pos? curr-var-count)
                               (not= ns-sym redefined-ns))
                       (findings/reg-finding! ctx (finding redefined-ns)))
                     (let [core-ns (case lang
                                     :clj 'clojure.core
                                     :cljs 'cljs.core)]
                       (when (and (not= ns-sym core-ns)
                                  (not (contains? (:clojure-excluded ns) var-sym))
                                  (var-info/core-sym? lang var-sym))
                         (when-not (:dependencies ctx)
                           (if-let [deferred (:deferred-core-redefs ctx)]
                             (swap! deferred conj {:ctx ctx :core-ns core-ns :var-sym var-sym
                                                   :finding (finding core-ns)})
                             (findings/reg-finding! ctx (finding core-ns)))))))))
               (when-not temp?
                 (when (and (not (identical? :off (-> config :linters :missing-docstring :level)))
                            (not (:private metadata))
                            (not (:doc metadata))
                            (not (:test metadata))
                            (not temp?)
                            (not (:imported-var metadata))
                            (not
                             (when-let [defined-by (:defined-by->lint-as metadata)]
                               (or
                                (one-of defined-by [clojure.test/deftest
                                                    clojure.core/deftype
                                                    clojure.core/defrecord
                                                    clojure.core/defprotocol
                                                    clojure.core/definterface])
                                (when (identical? :cljs lang)
                                  (one-of defined-by [cljs.core/deftype
                                                      cljs.core/defprotocol]))))))
                   (findings/reg-finding!
                    ctx
                    (node->line filename
                                expr
                                :missing-docstring
                                "Missing docstring.")))
                 (when (and (identical? :clj lang)
                            (= '-main var-sym))
                   ;; TODO: and lang = :clj
                   (when-not (:gen-class ns)
                     (when-not (identical? :off (-> config :linters :main-without-gen-class :level))
                       (findings/reg-finding!
                        ctx
                        (node->line filename
                                    expr
                                    :main-without-gen-class
                                    "Main function without gen-class."))))))))
           nil))))))

(defn reg-var-usage!
  [{:keys [base-lang namespaces dependencies] :as ctx}
   ns-sym usage]
  (when-not dependencies
    (when-not (:interop? usage)
      (let [outer-lang (ns-lang ctx)
            path [base-lang outer-lang ns-sym]
            usage (if (identical? outer-lang (:lang ctx))
                    usage
                    (assoc usage :ns-lang outer-lang))
            ;; Construction sites already set :config from the same ctx. Only
            ;; add it when missing, to avoid copying the VarUsage record.
            usage (if (:config usage)
                    usage
                    (assoc usage :config (:config ctx)))
            ;; TODO: can we do this via the ctx only?
            usage (if (and (not (:unresolved-symbol-disabled? usage))
                           (linter-disabled? ctx :unresolved-symbol))
                    (assoc usage :unresolved-symbol-disabled? true)
                    usage)]
        (swap! namespaces update-in path
               (fn [ns]
                 (update ns :used-vars (fnil conj []) usage)))))))

(defn reg-used-namespace!
  "Registers usage of required namespaced in ns."
  [{:keys [base-lang namespaces] :as ctx} ns-sym required-ns-sym]
  (swap! namespaces update-in [base-lang (ns-lang ctx) ns-sym :used-namespaces]
         conj required-ns-sym)
  ;; loads the namespace from the cache
  (swap! (:used-namespaces ctx) update base-lang conj required-ns-sym)
  ;; Capture per-usage kind for the macros-from-source feature so the
  ;; generated hook file can decide between :as and :as-alias on the
  ;; same evidence the analyzer already collects.
  (when-let [acc (:gen-macros-aliases-acc ctx)]
    (let [kind (cond
                 (:gen-macros-as-alias-only? ctx) :as-alias
                 (pos? (or (:syntax-quote-level ctx) 0)) :as-alias
                 :else :as)]
      (swap! acc conj {:ns required-ns-sym :kind kind}))))

(defn reg-proxied-namespaces!
  [{:keys [base-lang namespaces] :as ctx} ns-sym proxied-ns-syms]
  (swap! namespaces update-in [base-lang (ns-lang ctx) ns-sym :proxied-namespaces]
         into proxied-ns-syms))

(defn reg-alias!
  [{:keys [base-lang namespaces] :as ctx} ns-sym alias-sym aliased-ns-sym]
  (let [lang (ns-lang ctx)]
    (swap! namespaces
           (fn [n]
             (-> n
                 (assoc-in [base-lang lang ns-sym :qualify-ns alias-sym] aliased-ns-sym)
                 (assoc-in [base-lang lang ns-sym :aliases alias-sym] aliased-ns-sym))))))

(defn reg-used-alias!
  [{:keys [namespaces base-lang] :as ctx} ns-name name-sym]
  (swap! namespaces update-in
         [base-lang (ns-lang ctx) ns-name :used-aliases] conj name-sym))

(defn reg-binding!
  [ctx ns-sym binding]
  (when-not (or (:skip-reg-binding? ctx)
                (:clj-kondo/skip-reg-binding binding))
    (when (:analyze-locals? ctx)
      (analysis/reg-local! ctx (:filename ctx) binding))
    (when-not (or (:dependencies ctx) (:skip-lint ctx))
      (let [binding (if (:mark-bindings-used? ctx)
                      (assoc binding :clj-kondo/mark-used true)
                      binding)
            {:keys [base-lang namespaces]} ctx]
        (swap! namespaces update-in [base-lang (ns-lang ctx) ns-sym :bindings]
               conj binding))))
  nil)

(defn reg-destructuring-default!
  "Registers one default for every binding that reads its key: the default is
  unused only when none of them is used."
  [{:keys [base-lang namespaces ns] :as ctx} default bindings]
  (swap! namespaces
         update-in [base-lang (ns-lang ctx) (:name ns) :destructuring-defaults]
         conj (assoc default :bindings (vec bindings)))
  nil)

(defn reg-used-binding!
  [{:keys [base-lang namespaces filename dependencies
           local-use-tracker local-use-target] :as ctx} ns-sym binding usage]
  (when (and usage (:analyze-locals? ctx) (not (:clj-kondo/mark-used binding)))
    (analysis/reg-local-usage! ctx filename binding usage))
  (when-not dependencies
    (swap! namespaces update-in [base-lang (ns-lang ctx) ns-sym :used-bindings]
           conj binding))
  (when (and local-use-tracker (identical? binding local-use-target))
    (swap! local-use-tracker inc))
  nil)

(defn reg-required-namespaces!
  [{:keys [base-lang namespaces] :as ctx} ns-sym analyzed-require-clauses]
  (lint-conflicting-aliases! ctx (:required analyzed-require-clauses))
  (lint-unsorted-required-namespaces! ctx (:required analyzed-require-clauses))
  (let [path [base-lang (ns-lang ctx) ns-sym]
        ns (get-in @namespaces path)]
    (lint-duplicate-requires! ctx (:required ns) (:required analyzed-require-clauses))
    (swap! namespaces update-in path
           (fn [ns]
             (merge-with into ns analyzed-require-clauses))))
  nil)

(defn reg-imports!
  [{:keys [base-lang namespaces] :as ctx} ns-sym imports]
  (swap! namespaces update-in [base-lang (ns-lang ctx) ns-sym]
         (fn [ns]
           ;; TODO:
           ;; (lint-duplicate-imports! ctx (:required ns) ...)
           (update ns :imports merge imports)))
  (when (java/analyze-class-usages? ctx)
    (doseq [[k v] imports]
      (java/reg-class-usage! ctx (str v "." k) nil (assoc (meta k) :import true)))))

(defn class-name? [s]
  (let [^String s (str s)]
    (when-let [i (str/last-index-of s \.)]
      (or (let [should-be-capital-letter-idx (inc i)]
            (and (> (.length s) should-be-capital-letter-idx)
                 (Character/isUpperCase ^char (.charAt s should-be-capital-letter-idx))))
          (when-let [i (str/index-of s "_")]
            (pos? i))))))

(defn reg-unresolved-symbol!
  [ctx ns-sym sym {:keys [base-lang lang config
                          callstack] :as sym-info}]
  (when-not (or (:unresolved-symbol-disabled? sym-info)
                (config/unresolved-symbol-excluded ctx config
                                                   callstack sym)
                (let [symbol-name (name sym)]
                  (or (and
                       (> (count symbol-name) 1)
                       (str/starts-with? symbol-name "."))
                      (class-name? symbol-name))))
    (swap! (:namespaces ctx) update-in [base-lang (or (:ns-lang sym-info) lang) ns-sym :unresolved-symbols sym]
           (fnil conj [])
           sym-info))
  nil)

(defn reg-unresolved-var!
  [ctx ns-sym resolved-ns sym {:keys [base-lang lang config] :as sym-info}]
  (when-not (or
             (:unresolved-symbol-disabled? sym-info)
             (identical? :off (-> config :linters :unresolved-var :level))
             (config/unresolved-var-excluded config resolved-ns sym)
             (let [symbol-name (name sym)]
               (or (str/starts-with? symbol-name ".")
                   (class-name? symbol-name))))
    (swap! (:namespaces ctx) update-in
           [base-lang (or (:ns-lang sym-info) lang) ns-sym :unresolved-vars [resolved-ns sym]]
           (fnil conj [])
           sym-info))
  nil)

(defn reg-used-referred-var!
  [{:keys [base-lang namespaces] :as ctx}
   ns-sym var]
  (swap! namespaces update-in [base-lang (ns-lang ctx) ns-sym :used-referred-vars]
         conj var))

(defn reg-referred-all-var!
  [{:keys [base-lang namespaces] :as ctx}
   ns-sym referred-all-ns-sym var-sym]
  (swap! namespaces update-in [base-lang (ns-lang ctx) ns-sym :refer-alls referred-all-ns-sym :referred]
         conj var-sym))

(defn list-namespaces [{:keys [namespaces]}]
  (for [[_base-lang m] @namespaces
        [_lang nss] m
        [_ns-name ns] nss]
    ns))

(defn reg-used-import!
  [{:keys [base-lang namespaces] :as ctx}
   name-sym ns-sym package class-name expr opts]
  (swap! namespaces update-in [base-lang (ns-lang ctx) ns-sym :used-imports]
         conj class-name)
  (let [name-meta (meta name-sym)
        loc (or (meta expr)
                (meta class-name))
        name-sym-str (name name-sym)
        static-method-name (when (and (not= name-sym-str (str class-name))
                                      (not (str/includes? name-sym-str ".")))
                             name-sym-str)]
    (java/reg-class-usage! ctx
                           (str package "." class-name)
                           static-method-name
                           (assoc loc
                                  :call (:call opts)
                                  :name-row (or (:row name-meta) (:row loc))
                                  :name-col (or (:col name-meta) (:col loc))
                                  :name-end-row (or (:end-row name-meta) (:end-row loc))
                                  :name-end-col (or (:end-col name-meta) (:end-col loc))))))

(defn reg-unresolved-namespace!
  [{:keys [base-lang namespaces config callstack filename] :as ctx} ns-sym unresolved-ns]
  (when-not (identical? :off (-> config :linters :unresolved-namespace :level))
    (let [ns-groups (cons unresolved-ns (config/ns-groups-eduction ctx config unresolved-ns filename))
          excluded (config/unresolved-namespace-excluded-config config)]
      (when-not
          (or
           (some #(config/unresolved-namespace-excluded excluded %)
                 ns-groups)
           ;; unresolved namespaces in an excluded unresolved symbols call are not reported
           (config/unresolved-symbol-excluded ctx config callstack :dummy))
          (let [unresolved-ns (vary-meta unresolved-ns
                                         ;; since the user namespaces is present in each filesrc/clj_kondo/impl/namespace.clj
                                         ;; we must include the filename here
                                         ;; see #73
                                         assoc :filename filename)]
            (swap! namespaces update-in [base-lang (ns-lang ctx) ns-sym :unresolved-namespaces unresolved-ns]
                   (fnil conj [])
                   unresolved-ns))))))

(defn get-namespace [ctx base-lang lang ns-sym]
  (get-in @(:namespaces ctx) [base-lang lang ns-sym]))

(defn core-symbol-in-scope?
  "Cheap check that the bare symbol `sym` in this ctx still refers to
   clojure.core/`sym` (or cljs.core/`sym`). Pure ns/bindings lookup with no
   side effects. Use as a fast alternative to `resolve-name` when you only
   need to know whether a simple unqualified core symbol has been shadowed
   by a local, redefined in the current ns, refer'd from elsewhere, or
   excluded via `:refer-clojure :exclude`.

   Returns false if `sym` is shadowed/redefined/referred/excluded, true
   otherwise. Caller is responsible for confirming `sym` IS actually a core
   var to begin with - this helper does not consult `var-info/core-sym?`.

   `ns` is the current namespace, or the namespace of ctx if absent.
   A bare class symbol is checked the same way."
  ([ctx sym]
   (core-symbol-in-scope? ctx (get-namespace ctx (:base-lang ctx) (ns-lang ctx) (-> ctx :ns :name)) sym))
  ([ctx ns sym]
   (and (not (contains? (:bindings ctx) sym))
        (not (contains? (:referred-vars ns) sym))
        (not (contains? (:vars ns) sym))
        (not (contains? (:clojure-excluded ns) sym)))))

(defn next-token [^StringTokenizer st]
  (when (.hasMoreTokens st)
    (.nextToken st)))

(defn first-segment
  "Returns first segment dot-delimited string, only if there is at least
  one part after the first dot."
  [name-sym]
  (let [st (StringTokenizer. (str name-sym) ".")]
    (when-let [ft (next-token st)]
      (symbol ft))))

(defn check-shadowed-binding! [ctx name-sym expr]
  (let [config (:config ctx)
        level (-> config :linters :shadowed-var :level)]
    (when-not (identical? :off level)
      (when-let [{:keys [ns name]}
                 (let [ns-name (:name (:ns ctx))
                       lang (:lang ctx)
                       ns (get-namespace ctx (:base-lang ctx) (ns-lang ctx) ns-name)]
                   (if-let [v (get (:referred-vars ns)
                                   name-sym)]
                     v
                     (if (when-let [v (get (:vars ns) name-sym)]
                           (not (:in-comment v)))
                       {:ns (:name ns)
                        :name name-sym}
                       (let [clojure-excluded? (contains? (:clojure-excluded ns)
                                                          name-sym)
                             core-sym? (when-not clojure-excluded?
                                         (var-info/core-sym? lang name-sym))
                             special-form? (or (special-symbol? name-sym)
                                               (contains? var-info/special-forms name-sym))]
                         (when (or core-sym? special-form?)
                           {:ns (case lang
                                  :clj 'clojure.core
                                  :cljs 'cljs.core)
                            :name name-sym})))))]
        (when-not (config/shadowed-var-excluded? config name)
          (let [suggestions (get-in ctx [:config :linters :shadowed-var :suggest])
                suggestion (when suggestions
                             (get suggestions name))
                message (str "Shadowed var: " ns "/" name)
                message (if suggestion
                          (str message ". Suggestion: " suggestion)
                          message)]
            (findings/reg-finding! ctx (node->line (:filename ctx)
                                                   expr
                                                   :shadowed-var
                                                   message))))))))

(defn split-on-dots [name-sym]
  (vec (.split ^String (str name-sym) "\\.")))

(defn normalize-sym-name
  "Assumes simple symbol.
  Strips foo.bar.baz into foo if foo is a local or var, as it ignores property access in CLJS.
  When foo.bar is a known namespace, returns foo.bar/baz."
  [ctx sym]
  (let [lang (:lang ctx)]
    (if (identical? :cljs lang)
      (let [name-str (str sym)]
        (if (and
             (not (str/starts-with? name-str "."))
             (not (str/ends-with? name-str "."))
             (str/includes? name-str "."))
          (let [locals (:bindings ctx)
                sym-str (str sym)
                segments (split-on-dots sym-str)
                prefix-str (segments 0)
                prefix-sym (symbol prefix-str)
                the-ns (get-namespace ctx (:base-lang ctx) (ns-lang ctx) (-> ctx :ns :name))]
            (if (or (contains? locals prefix-sym)
                    (contains? (:vars the-ns) prefix-sym))
              prefix-sym
              (let [qualify-ns (:qualify-ns the-ns)
                    ns-resolved? (contains? qualify-ns sym)]
                (if ns-resolved? sym
                    (let [maybe-ns-str (str/join "." (subvec segments
                                                             0 (dec (count segments))))
                          maybe-ns (symbol maybe-ns-str)
                          ns-prefix? (= maybe-ns (get qualify-ns maybe-ns))]
                      (if ns-prefix?
                        ;; return fully qualified symbol
                        (symbol maybe-ns-str (peek segments))
                        (if-not (= "goog" prefix-str)
                          prefix-sym
                          sym)))))))
          sym))
      sym)))

(defn generated?
  "We assume that a node is generated by clj-kondo when it has no metadata or
  when it has the key :clj-kondo.impl/generated. For this purpose, we're only
  checking the whole expression or the first child (in the case of a list node)."
  [expr]
  (or (nil? (meta expr))
      (:clj-kondo.impl/generated expr)))

(defn lint-aliased-namespace
  "Check if a namespace symbol has an existing `:as` alias."
  [ctx ns-sym name-sym expr]
  ;; Reasons to not check the given symbol:
  ;; * it's already using an existing alias
  ;; * this lint is disabled
  ;; * this lint is configured to exclude the given namespace
  ;; * it's generated by clj-kondo
  ;; * current lang is cljs and the "interop" symbol is treated as a var:
  ;;   clojure.lang.Var -> clojure.lang/Var
  (let [expr (or (some-> expr :children first)
                 expr)]
    (when-not (or (contains? (:aliases (:ns ctx)) ns-sym)
                  (linter-disabled? ctx :aliased-namespace-symbol)
                  (config/aliased-namespace-symbol-excluded? (:config ctx) ns-sym)
                  (and (= :cljs (:lang ctx))
                       (not= name-sym (:value expr))))
      (when-not (generated? expr)
        (when-let [ns->aliases (:ns->aliases (:ns ctx))]
          (when-let [existing (ns->aliases ns-sym)]
            (findings/reg-finding!
             ctx
             (node->line
              (:filename ctx)
              expr
              :aliased-namespace-symbol
              (format "%s defined for %s: %s"
                      (if (= 1 (count existing))
                        "An alias is"
                        "Multiple aliases are")
                      ns-sym
                      (if (= 1 (count existing))
                        (first existing)
                        (str/join ", " (sort existing))))))))))))

(defn lint-as-aliased-usage
  "Check if a namespace symbol has an existing `:as` alias."
  [ctx ns-sym name-sym expr]
  (when expr
    (let [expr (if (meta name-sym)
                 name-sym expr)]
      (when-let [ns-sym (get (:qualify-ns (:ns ctx)) ns-sym)]
        (when (some-> ns-sym meta :alias meta :as-alias)
          (let [sql (:syntax-quote-level ctx)]
            (when (or (not sql)
                      (zero? sql))
              (findings/reg-finding!
               ctx
               (node->line
                (:filename ctx)
                expr
                :aliased-namespace-var-usage
                (format "Namespace only aliased but wasn't loaded: %s"
                        ns-sym))))))))))

(defn lint-discouraged-var! [ctx call-config resolved-ns fn-name filename row end-row col end-col fn-sym arity-info expr call-position?]
  (when-let [discouraged-var-config
             (get-in call-config [:linters :discouraged-var])]
    (when-not (or (identical? :off (:level discouraged-var-config))
                  (and (:level discouraged-var-config)
                       (= 1 (count discouraged-var-config))))
      (let [lint-var
            (fn [ns-name]
              (let [fn-lookup-sym (symbol (str ns-name) (str fn-name))]
                (when-let [cfg (get discouraged-var-config fn-lookup-sym)]
                  (when-not (or (identical? :off (:level cfg))
                                (:clj-kondo.impl/generated expr))
                    (let [arities (:arities cfg)
                          arity (:arity arity-info)
                          positions (if-let [p (:positions cfg)]
                                      (set p)
                                      #{:call :value})]
                      (when (and (contains? positions (if call-position? :call :value))
                                 (or (not arity-info)
                                     (not arities)
                                     (not arity)
                                     (let [called-arity (or (when (contains? (:fixed-arities arity-info) arity)
                                                              arity)
                                                            (let [varargs-min-arity (:varargs-min-arity arity-info)]
                                                              (when (and varargs-min-arity (>= arity varargs-min-arity))
                                                                :varargs)))]
                                       (contains? (set arities) called-arity)))
                                 (let [langs (:langs cfg)]
                                   (or (not langs)
                                       (contains? (set langs) (:lang ctx)))))
                        (findings/reg-finding! ctx {:filename filename
                                                    :level (:level cfg)
                                                    :row row
                                                    :end-row end-row
                                                    :col col
                                                    :end-col end-col
                                                    :type :discouraged-var
                                                    :message (or (:message cfg)
                                                                 (str "Discouraged var: " fn-sym))})))))))]
        (lint-var (str resolved-ns))
        (run! lint-var (config/ns-groups-eduction ctx call-config resolved-ns filename))))))

;; A qualified symbol in hook output resolves without a require in the calling namespace.
(defn unresolved-ns-result [expr ns-sym name-sym]
  (let [name-node (or (some-> expr :children first) expr)
        var-name (symbol (name name-sym))]
    (if (:clj-kondo.impl/generated name-node)
      {:ns ns-sym
       :name var-name}
      {:name var-name
       :unresolved? true
       :unresolved-ns ns-sym})))

(defn- warn-reflection-on-interop [ctx call? expr]
  (if call?
    (findings/warn-reflection ctx expr)
    (when-let [ctor-expr (:constructor-expr ctx)]
      (findings/warn-reflection ctx ctor-expr))))

(defn core-qualify-ns
  "Returns the :qualify-ns entries for the core namespace of lang."
  [lang]
  (if (identical? :cljs lang)
    {'cljs.core 'cljs.core
     'clojure.core 'cljs.core}
    {'clojure.core 'clojure.core}))

(defn resolve-name
  [ctx call? ns-name name-sym expr]
  (let [lang (:lang ctx)
        outer-lang (ns-lang ctx)
        ns (cond-> (get-namespace ctx (:base-lang ctx) outer-lang ns-name)
             (not (identical? lang outer-lang))
             (update :qualify-ns merge (core-qualify-ns lang)))
        cljs? (identical? :cljs lang)
        not-quoted? (not (:quoted ctx))]
    (if-let [ns* (namespace name-sym)]
      (let [name-str (name name-sym)]
        (if (re-matches #"\d+" name-str)
          (recur (assoc ctx ::original-name (or (::original-name ctx) name-sym))
                 call? ns-name (symbol ns*) expr)
          (let [ns* (if cljs? (str/replace ns* #"\$macros$" "")
                        ns*)
                ns-sym (symbol ns*)]
            (or (when-let [ns* (or (get (:qualify-ns ns) ns-sym)
                                   (when (or (config/unresolved-namespace-excluded
                                              (config/unresolved-namespace-excluded-config (:config ctx)) ns-sym)
                                             (and (:data-readers ctx)
                                                  (identical? :val (:clj-kondo.internal/map-position expr))))
                                     ns-sym)
                                   ;; referring to the namespace we're in
                                   (when (= (:name ns) ns-sym)
                                     ns-sym))]
                  (when not-quoted?
                    (lint-aliased-namespace ctx ns-sym name-sym expr)
                    (lint-as-aliased-usage ctx ns-sym name-sym expr))
                  (let [core? (or (= 'clojure.core ns*)
                                  (= 'cljs.core ns*))
                        [var-name interop] (if cljs?
                                             (str/split (name name-sym) #"\." 2)
                                             [(name name-sym)])
                        var-name (symbol var-name)
                        resolved-core? (and core?
                                            (var-info/core-sym? lang var-name))
                        alias? (contains? (:aliases ns) ns-sym)]
                    (when alias?
                      (reg-used-alias! ctx ns-name ns-sym))
                    (cond->
                        {:ns ns*
                         :name var-name
                         :interop? (and cljs? (boolean interop))}
                      alias?
                      (assoc :alias ns-sym)
                      core?
                      (assoc :resolved-core? resolved-core?))))
                (when-let [[class-name package]
                           (or (find (:imports ns) ns-sym)
                               (when (identical? :clj lang)
                                 (or (when-let [[class fq] (find var-info/default-import->qname ns-sym)]
                                       ;; TODO: fix in default-import->qname
                                       [class (str/replace fq (str/re-quote-replacement (str "." class)) "")])
                                     (when-let [fq (get var-info/default-fq-imports ns-sym)]
                                       (let [fq (str fq)
                                             splitted (split-on-dots fq)
                                             package (symbol (str/join "." (butlast splitted)))
                                             name* (symbol (last splitted))]
                                         [name*
                                          package]))))
                               (when cljs?
                                 (find (:referred-globals ns) ns-sym)))]
                  (reg-used-import! ctx name-sym ns-name package class-name expr {:call call?})
                  (warn-reflection-on-interop ctx call? expr)
                  {:interop? true
                   :ns (symbol (str package "." class-name))
                   :name (symbol (name name-sym))})
                (if (identical? :clj lang)
                  (if (and (not (one-of ns* ["clojure.core"]))
                           (class-name? ns*))
                    (do (java/reg-class-usage! ctx ns* (name name-sym) (meta expr) (meta name-sym) {:call call?})
                        (warn-reflection-on-interop ctx call? expr)
                        {:interop? true
                         :ns ns-sym
                         :name (symbol (name name-sym))})
                    (unresolved-ns-result expr ns-sym name-sym))
                  (if cljs?
                    ;; see https://github.com/clojure/clojurescript/blob/6ed949278ba61dceeafb709583415578b6f7649b/src/main/clojure/cljs/analyzer.cljc#L781
                    (if-not (one-of ns* ["js" "goog"
                                         "Math" "String"])
                      (unresolved-ns-result expr ns-sym name-sym)
                      (let [var-name (-> (str/split (name name-sym) #"\." 2) first symbol)
                            {:keys [row end-row col end-col]} (meta expr)]
                        ;; interop calls don't make it into linters/lint-var-usage,
                        ;; this is why we call discouraged var here
                        (lint-discouraged-var! ctx (:config ctx) ns-sym var-name
                                               (:filename ctx)
                                               row end-row col end-col
                                               (symbol (str ns-sym) ns*)
                                               nil expr true)
                        nil))
                    (unresolved-ns-result expr ns-sym name-sym)))))))
      (or
       (when (and call?
                  (special-symbol? name-sym))
         {:ns (case lang
                :clj 'clojure.core
                :cljs 'cljs.core)
          :name name-sym
          :resolved-core? true})
       (let [name-sym (if cljs?
                        ;; although we also check for CLJS in normalize-sym, we
                        ;; already know cljs? here
                        (normalize-sym-name ctx name-sym)
                        name-sym)]
         (if (and cljs? (namespace name-sym))
           (recur ctx call? ns-name name-sym expr)
           (or
            (when-let [[k v] (find (:referred-vars ns)
                                   name-sym)]
              (reg-used-referred-var! ctx ns-name k)
              v)
            (when (contains? (:vars ns) name-sym)
              {:ns (:name ns)
               :name name-sym})
            (when-let [[name-sym* package]
                       (or (if cljs?
                             ;; CLJS allows imported classes to be used like this: UtcDateTime.fromTimestamp
                             (let [fs (first-segment name-sym)]
                               (or (find (:imports ns) fs)
                                   (when cljs?
                                     (find (:referred-globals ns) fs))))
                             (find (:imports ns) name-sym))
                           (when (identical? :clj lang)
                             (when-let [[class fq] (find var-info/default-import->qname name-sym)]
                               ;; TODO: fix in default-import->qname
                               [class (str/replace fq (str/re-quote-replacement (str "." class)) "")]))
                           ;; (find var-info/default-import->qname name-sym)
                           (when (identical? :clj lang)
                             (when-let [v (get var-info/default-fq-imports name-sym)]
                               (let [splitted (split-on-dots v)
                                     package (symbol (str/join "." (butlast splitted)))
                                     name* (symbol (last splitted))]
                                 [name* package]))))]
              (reg-used-import! ctx name-sym ns-name package name-sym* expr {:call call?})
              (warn-reflection-on-interop ctx call? expr)
              {:ns package
               :interop? true
               :name name-sym*})
            (let [clojure-excluded? (contains? (:clojure-excluded ns)
                                               name-sym)]
              (if (or
                   ;; check core-sym
                   (when-not clojure-excluded?
                     (var-info/core-sym? lang name-sym))
                   ;; check special form
                   (and call?
                        (contains? var-info/special-forms name-sym)))
                {:ns (case lang
                       :clj 'clojure.core
                       :cljs 'cljs.core)
                 :name name-sym
                 :resolved-core? true}
                (or (when cljs?
                      (when-let [ns* (get (:qualify-ns ns) name-sym)]
                        (let [m (meta ns*)]
                          (when (or (= name-sym ns*)
                                    (string? (:raw-name m))
                                    (:require-global m))
                            (reg-used-alias! ctx ns-name name-sym)
                            {:ns ns*
                             :name name-sym}))))
                    (let [referred-all-ns (some (fn [[k {:keys [excluded]}]]
                                                  (when-not (contains? excluded name-sym)
                                                    k))
                                                (:refer-alls ns))]
                      (if (and (not referred-all-ns)
                               (class-name? name-sym))
                        (do (java/reg-class-usage! ctx (str name-sym) nil (meta expr))
                            (warn-reflection-on-interop ctx call? expr)
                            {:interop? true})
                        {:ns (or referred-all-ns :clj-kondo/unknown-namespace)
                         :name (or (::original-name ctx) name-sym)
                         :unresolved? true
                         :clojure-excluded? clojure-excluded?}))))))))))))

#_
(do
  (def resolve-name* resolve-name)

  (defn resolve-name [ctx call? ns-name name-sym expr]
    (prn :resolve)
    (let [x (resolve-name* ctx call? ns-name name-sym expr)]
      (prn x)
      x)))

;;;; Scratch

(comment)

(defn reg-protocol-impl! [{:keys [base-lang namespaces] :as ctx} ns-name protocol-impl]
  (let [path [base-lang (ns-lang ctx) ns-name]]
    (swap! namespaces update-in path
           (fn [ns]
             (update ns :protocol-impls (fnil conj []) protocol-impl)))))
