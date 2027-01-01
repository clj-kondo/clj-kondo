(ns clj-kondo.impl.types
  {:no-doc true}
  (:refer-clojure :exclude [keyword select-keys get-in])
  (:require
   [clj-kondo.impl.config :as config]
   [clj-kondo.impl.findings :as findings]
   [clj-kondo.impl.types.clojure.core :refer [clojure-core cljs-core]]
   [clj-kondo.impl.types.clojure.set :refer [clojure-set]]
   [clj-kondo.impl.types.clojure.string :refer [clojure-string]]
   [clj-kondo.impl.types.clojure.test :refer [clojure-test]]
   [clj-kondo.impl.types.utils :as type-utils]
   [clj-kondo.impl.utils :as utils :refer
    [tag sexpr select-keys get-in]]
   [clojure.string :as str]))

(set! *warn-on-reflection* true)

(def known-types
  #{:string
    :char-sequence
    :seqable
    :int
    :long
    :short
    :number
    :pos-int
    :nat-int
    :neg-int
    :double
    :byte
    :ratio
    :vector
    :sequential
    :associative
    :coll
    :ideref
    :ifn
    :stack
    :map
    :nil
    :set
    :sorted-set
    :fn
    :keyword
    :symbol
    :transducer
    :list
    :seq
    :sorted-map
    :boolean
    :true
    :false
    :truthy
    :atom
    :future
    :regex
    :char
    :seqable-or-transducer
    :throwable
    :any
    :float
    :var
    :ilookup
    :array
    :inst
    :class
    :imeta
    :iobj
    :ireference})

(def built-in-specs
  {'clojure.core clojure-core
   'cljs.core cljs-core
   'clojure.set clojure-set
   'clojure.string clojure-string
   'clojure.test clojure-test})

(def predicate->tag
  "Core type predicates mapped to the type each proves about its argument."
  '{string? :string number? :number int? :int integer? :int pos-int? :pos-int
    nat-int? :nat-int neg-int? :neg-int double? :double float? :float
    ratio? :ratio map? :map vector? :vector seq? :seq seqable? :seqable
    coll? :coll keyword? :keyword symbol? :symbol set? :set list? :list
    char? :char boolean? :boolean fn? :fn ifn? :ifn associative? :associative
    sequential? :sequential var? :var nil? :nil})

(def class->tag
  "JVM classes mapped to the type an instance? check proves about its argument."
  '{clojure.lang.IMeta :imeta
    clojure.lang.IObj :iobj
    clojure.lang.IReference :ireference
    clojure.lang.IDeref :ideref
    clojure.lang.IAtom :atom
    clojure.lang.IAtom2 :atom
    clojure.lang.Atom :atom
    clojure.lang.Var :var
    clojure.lang.IPersistentCollection :coll
    clojure.lang.Associative :associative
    clojure.lang.IPersistentMap :map
    clojure.lang.IPersistentVector :vector
    clojure.lang.IPersistentSet :set
    clojure.lang.IPersistentStack :stack
    clojure.lang.IPersistentList :list
    clojure.lang.Sequential :sequential
    clojure.lang.Seqable :seqable
    clojure.lang.ISeq :seq
    clojure.lang.IFn :ifn
    clojure.lang.ILookup :ilookup
    clojure.lang.Keyword :keyword
    clojure.lang.Symbol :symbol
    java.lang.String :string
    java.lang.Number :number
    java.lang.CharSequence :char-sequence})

(def cljs-type->tag
  "cljs.core types mapped to the type an instance? check proves about its argument."
  '{Atom :atom
    Var :var
    Keyword :keyword
    Symbol :symbol})

(def cljs-protocol->tag
  "cljs.core protocols mapped to the type a satisfies? check proves about its argument."
  '{IMeta :imeta
    IWithMeta :iobj
    IDeref :ideref
    IReset :atom
    ISwap :atom
    ICollection :coll
    IAssociative :associative
    IMap :map
    IVector :vector
    ISet :set
    IStack :stack
    IList :list
    ISequential :sequential
    ISeqable :seqable
    ISeq :seq
    IFn :ifn
    ILookup :ilookup})

(def is-a-relations
  {:string #{:char-sequence :seqable}
   :char-sequence #{:seqable}
   :int #{:number}
   :long #{:number}
   :short #{:number}
   :pos-int #{:int :nat-int :number}
   :nat-int #{:int :number}
   :neg-int #{:int :number}
   :double #{:number}
   :float #{:number}
   :byte #{:number}
   :ratio #{:number}
   :vector #{:seqable :sequential :associative :coll :ifn :stack :ilookup :iobj :imeta}
   :map #{:seqable :associative :coll :ifn :ilookup :iobj :imeta}
   :nil #{:seqable}
   :coll #{:seqable :iobj :imeta}
   :set #{:seqable :coll :ifn :ilookup :iobj :imeta}
   :sorted-set #{:set :seqable :coll :ifn :ilookup :iobj :imeta}
   :fn #{:ifn :iobj :imeta}
   :keyword #{:ifn}
   :symbol #{:ifn :iobj :imeta}
   :associative #{:seqable :coll :ifn :ilookup :iobj :imeta}
   :transducer #{:ifn :fn :iobj :imeta}
   :list #{:seq :sequential :seqable :coll :stack :iobj :imeta}
   :seq #{:seqable :sequential :coll :iobj :imeta}
   :sequential #{:coll :seqable :iobj :imeta}
   :sorted-map #{:map :seqable :associative :coll :ifn :ilookup :iobj :imeta}
   :true #{:boolean}
   :false #{:boolean}
   :atom #{:ideref :ireference :imeta}
   :future #{:ideref}
   :var #{:ideref :ifn :ireference :imeta}
   :stack #{:iobj :imeta}
   :iobj #{:imeta}
   :ireference #{:imeta}
   :array #{:seqable :ilookup}})

(def cljs-is-a-relations
  "is-a relations for ClojureScript only."
  {:var #{:iobj}})

(def could-be-relations
  {:boolean #{:true :false}
   :char-sequence #{:string}
   ;; Subtypes and widening primitive conversions (int can widen to float/double)
   :int #{:neg-int :nat-int :pos-int :long :short :float :double :number}
   :long #{:int :neg-int :nat-int :pos-int :short :float :double :number}
   :short #{:int :long :neg-int :nat-int :pos-int :float :double :number}
   :pos-int #{:long :short :float :double :number}
   :nat-int #{:pos-int :long :short :float :double :number}
   :neg-int #{:long :short :float :double :number}
   :byte #{:int :long :short :float :double :number}
   :float #{:double :number}
   :double #{:float :number}
   :number #{:neg-int :pos-int :nat-int :int :long :short :double :byte :ratio :float}
   :coll #{:map :sorted-map :vector :set :sorted-set :list :associative :seq
           :sequential :ifn :stack :ilookup}
   :seqable #{:coll :vector :set :sorted-set :map :associative
              :char-sequence :string :nil
              :list :seq :sequential :ifn :stack :sorted-map :ilookup :array
              :iobj :imeta}
   :associative #{:map :vector :sequential :stack :sorted-map}
   :ifn #{:fn :transducer :symbol :keyword :map :set :sorted-set :vector
          :associative :seqable :coll :sequential :stack :sorted-map :var
          :ideref :ilookup :iobj :imeta :ireference}
   :fn #{:transducer}
   :seq #{:list :stack}
   :stack #{:list :vector :seq :sequential :seqable :coll :ifn :associative :ilookup}
   :sequential #{:seq :list :vector :ifn :associative :stack :ilookup}
   :map #{:sorted-map}
   :set #{:sorted-set}
   :ideref #{:atom :future :var :ifn :iobj :imeta :ireference}
   ;; a cljs var takes with-meta
   :var #{:iobj}
   :ilookup #{:map :set :sorted-set :sorted-map :coll :seqable :ifn :associative
              :vector :sequential :stack :array :iobj :imeta}
   :imeta #{:iobj :ireference :atom :var :ideref :ifn :fn :transducer :symbol
            :vector :map :sorted-map :set :sorted-set :list :seq :coll
            :associative :sequential :stack :seqable :ilookup}
   :iobj #{:ireference :var :ideref :ifn :fn :transducer :symbol :vector :map :sorted-map
           :set :sorted-set :list :seq :coll :associative :sequential :stack
           :seqable :ilookup}
   :ireference #{:atom :var :ideref :ifn :iobj}})

(def misc-types #{:boolean :atom :future :regex :char :class :inst})

(defn nilable? [k]
  (= "nilable" (namespace k)))

(defn unnil
  "Returns the non-nilable version of k when it's nilable. Returns k otherwise."
  [k]
  (if (nilable? k)
    (clojure.core/keyword (name k))
    k))

(def labels
  {:nil "nil"
   :string "string"
   :number "number"
   :int "integer"
   :long "long"
   :short "short"
   :double "double"
   :float "float"
   :pos-int "positive integer"
   :nat-int "natural integer"
   :neg-int "negative integer"
   :byte "byte"
   :ratio "ratio"
   :seqable "seqable collection"
   :seq "seq"
   :vector "vector"
   :stack "stack (list, vector, etc.)"
   :associative "associative collection"
   :map "map"
   :coll "collection"
   :list "list"
   :regex "regular expression"
   :char "character"
   :boolean "boolean"
   :true "boolean"
   :false "boolean"
   :truthy "truthy value"
   :atom "atom"
   :future "future"
   :ideref "deref"
   :fn "function"
   :ifn "function"
   :keyword "keyword"
   :symbol "symbol"
   :transducer "transducer"
   :seqable-or-transducer "seqable or transducer"
   :set "set"
   :sorted-set "sorted set"
   :char-sequence "char sequence"
   :sequential "sequential collection"
   :throwable "throwable"
   :sorted-map "sorted map"
   :var "var"
   :ilookup "ILookup"
   :array "array"
   :class "class"
   :inst "instant"
   :imeta "IMeta"
   :iobj "IObj"
   :ireference "IReference"})

(defn label [k]
  (cond
    (map? k) (recur (:type k))
    (nilable? k)
    (str (get labels (unnil k)) " or nil")
    :else (get labels k)))

(defn match? [actual expected]
  (cond
    (keyword? actual)
    (or (identical? actual expected)
        (identical? actual :any)
        ;; some truthy value of unknown type, see types.utils/truthy-part.
        ;; It matches every type except a falsy one, also in its compact
        ;; :nilable/false spelling
        (and (identical? actual :truthy)
             (not (type-utils/always-falsy? expected)))
        (identical? expected :any)
        (contains? (get is-a-relations actual) expected)
        (contains? (get could-be-relations actual) expected)
        (let [k (unnil actual)
              target (unnil expected)]
          (or
           (identical? k target)
           ;; :nilable/any, ah well..
           (identical? :any target)
           (contains? (get is-a-relations k) target)
           (contains? (get could-be-relations k) target)
           ;; lenient: someone emitted an unexpected type
           (not (contains? known-types k))))
        (and (identical? actual :nil) (or (nilable? expected)
                                          (identical? :seqable expected))))
    (map? actual) (recur (:type actual) expected)
    (set? actual) (some #(match? % expected) actual)))

;; TODO: we could look more intelligently at the source of the tag, e.g. if it
;; is not a third party String type
(defn tag-from-meta
  [meta-tag]
  (case meta-tag
    void :nil
    (boolean) :boolean
    (Boolean java.lang.Boolean) :nilable/boolean
    (byte) :byte
    (Byte java.lang.Byte) :nilable/byte
    (Number java.lang.Number) :nilable/number
    (int) :int
    (Integer java.lang.Integer) :nilable/int
    (long) :long
    (Long java.lang.Long) :nilable/long
    (short) :short
    (Short java.lang.Short) :nilable/short
    (double) :double
    (float) :float
    (Double java.lang.Double) :nilable/double
    (Float java.lang.Float) :nilable/float
    (ratio?) :ratio
    (CharSequence java.lang.CharSequence) :nilable/char-sequence
    (String java.lang.String) :nilable/string ;; as this is now way to
    ;; express non-nilable,
    ;; we'll go for the most
    ;; relaxed type
    (char) :char
    (Character java.lang.Character) :nilable/char
    (Seqable clojure.lang.Seqable) :seqable
    (java.util.List) :nilable/list
    (class) :class
    (Class java.lang.Class) :nilable/class
    (Date java.util.Date) :nilable/inst
    (Future java.util.concurrent.Future) :nilable/future
    (future) :future
    nil))

(defn number->tag [v]
  (cond (int? v)
        (cond (pos-int? v) :pos-int
              (nat-int? v) :nat-int
              (neg-int? v) :neg-int)
        (ratio? v) :ratio
        (double? v) :double
        :else :number))

(declare expr->tag)

(defn map-key [ctx expr]
  (case (tag expr)
    :token (cond
             (:prefix expr)
             (let [f (sexpr expr)]
               (if (symbol? f)
                 (clojure.core/symbol
                  (str (:prefix expr))
                  (name f))
                 (if (keyword? f)
                   (clojure.core/keyword (str (:prefix expr))
                                         (name (:k expr)))
                   f)))
             (:namespaced? expr)
             (let [k (:k expr)
                   kname (name (:k expr))]
               (if-let [kns (namespace k)]
                 (let [kns (symbol kns)
                       kns (some-> ctx :ns :qualify-ns (get kns))
                       res (if kns (clojure.core/keyword (str kns) kname)
                               (sexpr expr))]
                   res)
                 (if-let [kns (some-> ctx :ns :name)]
                   (clojure.core/keyword (str kns) kname)
                   (sexpr expr))))

             :else
             (sexpr expr))
    ;; single level only, ''x is the list (quote x), not x
    :quote (let [child (first (:children expr))]
             (if (identical? :token (tag child))
               (map-key ctx child)
               ::unknown))
    ::unknown))

(defn static-map-key?
  "Whether a map key expr evaluates to a statically known value: a
  self-evaluating token or a quoted form. An unquoted symbol or a computed
  form can evaluate to any key."
  [ctx expr]
  (or (:quoted ctx)
      (case (tag expr)
        :token (not (utils/symbol-token? expr))
        :quote true
        false)))

(defn known-map-key?
  "Whether map-key returned an actual key. nil and false are valid keys,
  compare against the sentinel, not truthiness."
  [k]
  (not (identical? ::unknown k)))

(defn map->tag [ctx expr]
  (let [children (:children expr)
        all-known? (volatile! true)
        val (reduce (fn [acc [k e]]
                      ;; A quoted collection is static but map-key cannot
                      ;; extract it, so it opens the map, like a dynamic key
                      (if (static-map-key? ctx k)
                        (let [mk (map-key ctx k)]
                          (if (known-map-key? mk)
                            (let [t (expr->tag ctx e)
                                  m (meta e)]
                              ;; NOTE: be careful to not include any
                              ;; non-serializable data here, see issue #2165
                              (assoc acc mk (cond-> (select-keys m [:row :end-row :col :end-col])
                                              t (assoc :tag t))))
                            (do (vreset! all-known? false)
                                acc)))
                        (do (vreset! all-known? false)
                            acc)))
                    {} (partition 2 children))]
    (cond-> {:type :map
             :val val}
      ;; a generated literal, e.g. a hook's placeholder map, is no evidence
      ;; of absence unless the hook marked it with :clj-kondo/closed
      ;; metadata, and a dynamic or inextractable key could be any key: only
      ;; a map whose every key is statically known is closed
      (and @all-known?
           (let [m (meta expr)]
             (and (:row m)
                  (or (:clj-kondo/closed m)
                      (not (or (:clj-kondo.impl/generated expr)
                               (:clj-kondo.impl/generated m)))))))
      (assoc :closed true))))

(defn destructured-key-tag
  "Value tag for map key `dk` of a destructuring form whose init has tag
  `form-tag`: the key's value type of a concrete map, provably :nil when the
  key is missing from a closed one, and a per-key deferred lookup via
  :kw-calls for a {:call ..} init, resolved at lint time like keyword access
  on the call itself. A defaulted binding gets no tag, its runtime value may
  be the :or default."
  [form-tag dk defaulted]
  (when-not defaulted
    (cond (identical? :map (:type form-tag))
          (if-let [e (find (:val form-tag) dk)]
            (:tag (val e))
            (when (:closed form-tag) :nil))
          (and (:call form-tag) (keyword? dk))
          (let [c (:call form-tag)]
            {:call (assoc c :kw-calls ((fnil conj []) (:kw-calls c) dk))}))))

(defn called-arity [arities arity]
  (or (get arities arity)
      (when-let [v (:varargs arities)]
        (if-let [ma (:min-arity v)]
          (when (>= arity ma)
            v)
          ;; :min-arity isn't present, the arities were specified by a user
          v))))

(defn non-nil-tag?
  "True when a value of type `t` can never be nil."
  [t]
  (and (keyword? t)
       (or (identical? :truthy t)
           (not (or (identical? :any t)
                    (nilable? t)
                    (match? t :nil))))))

(defn truthy-tag?
  "True when a value of type `t` can never be nil or false."
  [t]
  (and (keyword? t)
       (or (identical? :truthy t)
           (identical? :true t)
           (and (non-nil-tag? t)
                (not (match? t :boolean))))))

(defn constant-verdict
  "Returns :always-true or :always-false when a value of type `t` decides the
  same branch on every run, else nil. Used both while analyzing and afterwards,
  so that a condition is judged the same either way. With `nil-test?` the
  branch is decided by nilness rather than truthiness, as in if-some, where a
  boolean always takes the then branch."
  ([t] (constant-verdict t false))
  ([t nil-test?]
   (let [takes-then? (if nil-test? non-nil-tag? truthy-tag?)
         ;; false takes the then branch of if-some, it is not nil
         takes-else? (if nil-test?
                       #(identical? :nil %)
                       type-utils/falsy-keyword?)]
     (when-let [t (type-utils/truthiness-tag t)]
       (cond (takes-else? t) :always-false
             (takes-then? t) :always-true
             (and (set? t) (seq t))
             (cond (every? takes-else? t) :always-false
                   (every? takes-then? t) :always-true))))))

(defn ret-tag-from-call
  [ctx call _expr]
  ;; Note, we need to return maps here because we are adding row and col later on.
  (or (:ret call)
      (when (not (:unresolved? call))
        (or (when-let [ret (:ret call)]
              {:tag ret})
            (when-let [arg-types (:arg-types call)]
              (let [called-ns (:resolved-ns call)
                    called-name (:name call)]
                (if-let [spec
                         (or
                          (config/type-mismatch-config (:config ctx) called-ns called-name)
                          (get-in built-in-specs [called-ns called-name]))]
                  (or
                   (when-let [a (:arities spec)]
                     (when-let [ca (called-arity a (:arity call))]
                       (when-let [t (:ret ca)]
                         {:tag t})))
                   (if-let [fn-spec (:fn spec)]
                     (when-let [t (fn-spec @arg-types)]
                       {:tag t})
                     (when-let [t (:ret spec)]
                       {:tag t})))
                  ;; we delay resolving this call, because we might find the spec for by linting other code
                  ;; see linters.clj
                  {:call (select-keys call [:filename :type :lang :base-lang :resolved-ns :ns :name :arity])})))))
      ;; Keyword calls are handled differently, we try to resolve the return
      ;; type dynamically for the 1-arity version.
      (let [nm (:name call)
            arg-types (:arg-types call)
            arg-types (when arg-types (deref arg-types))
            arg-count (count arg-types)]
        (when (and (keyword? nm)
                   (= 1 arg-count))
          (when-let [arg-type (first arg-types)]
            ;; an entry carries a deferred call under its :tag, see
            ;; add-arg-type-from-call
            (let [call* (:call (:tag arg-type))]
              (if call*
                {:call (assoc call*
                              ;; build chain of keyword calls
                              :kw-calls ((fnil conj []) (:kw-calls call*)
                                                        nm))}
                (let [lookup (fn lookup [t]
                               (cond (set? t)
                                     (type-utils/union-of lookup t)
                                     (identical? :keys (:op t))
                                     (let [v (or (get (:req t) nm)
                                                 (some->> (get (:opt t) nm)
                                                          (type-utils/union-type :nil)))]
                                       ;; keyword access on nil is nil
                                       (if (and v (:nilable t))
                                         (type-utils/union-type :nil v)
                                         v))
                                     ;; keyword access on provable nil is nil
                                     (identical? :nil t)
                                     :nil
                                     :else
                                     (when-let [v (:val t)]
                                       ;; a closed literal map without the key provably
                                       ;; yields nil. A present key with an unknown value
                                       ;; type stays unknown
                                       (if-let [e (find v nm)]
                                         (val e)
                                         (when (:closed t) :nil)))))]
                  (when-let [t (lookup (:tag arg-type))]
                    {:tag t})))))))))

(defn- array-class-literal? [sym]
  (when (and (symbol? sym) (namespace sym))
    (re-matches #"\d+" (name sym))))

(defn tag-from-usage
  [ctx usage expr]
  ;; Note, we need to return maps here because we are adding row and col later on.
  (when-not (:unresolved? usage)
    (let [called-ns (:resolved-ns usage)
          called-name (:name usage)
          conf (config/type-mismatch-config (:config ctx) called-ns called-name)
          tag (:type conf)]
      (cond
        tag {:tag tag}

        ;; Check if this is an array class literal
        ;; (Clojure 1.12+) would emit those as :class tags (type String/1) => java.lang.Class
        (and (identical? :clj (:lang ctx))
             (array-class-literal? (:value expr)))
        {:tag :class}

        :else {:usage (or tag
                          (select-keys usage [:filename :type :lang :base-lang :resolved-ns :ns :name
                                              :in-comment]))}))))

(defn keyword
  "Converts tagged item into single keyword, if possible."
  [maybe-tag]
  (if (keyword? maybe-tag) maybe-tag
      (when (map? maybe-tag)
        (if (identical? :map (:type maybe-tag))
          :map
          (when-let [t (:tag maybe-tag)]
            (keyword t))))))

(defn spec-from-list-expr [{:keys [calls-by-id] :as ctx} expr]
  (when-let [id (:id expr)]
    (when-let [call (get @calls-by-id id)]
      (ret-tag-from-call ctx call expr))))

(defn expr->tag [{:keys [bindings lang quoted] :as ctx} expr]
  (let [t (tag expr)
        quoted? (or quoted (identical? :edn lang))
        ret (case t
              :map (map->tag ctx expr)
              :vector :vector
              :set :set
              :list (if quoted? :list
                        (:tag (spec-from-list-expr ctx expr))) ;; a call we know nothing about
              :fn :fn
              :multi-line :string
              :token (let [v (sexpr expr)]
                       (cond
                         (nil? v) :nil
                         (symbol? v) (if quoted? :symbol
                                         (when-let [b (get bindings v)]
                                           ;; a flow-narrowed tag (see narrow-bindings) takes precedence over the declared tag
                                           (or (:narrowed-tag (meta b))
                                               (:tag b))))
                         (boolean? v) :boolean
                         (string? v) :string
                         (keyword? v) :keyword
                         (number? v) (number->tag v)
                         (char? v) :char))
              :regex :regex
              :quote (expr->tag (assoc ctx :quoted true) (first (:children expr)))
              :var :var
              nil)]
    ;; (prn (sexpr expr) '-> ret)
    ret))

(defn primitive-coercion?
  "Returns true if call is a call of long or double."
  [call]
  (and (utils/one-of (:name call) [long double])
       (utils/one-of (:resolved-ns call) [clojure.core cljs.core])))

(defn primitive-local?
  "Returns true if expr is a local that holds a primitive long or double."
  [ctx expr]
  (when (identical? :token (tag expr))
    (:primitive (meta (get (:bindings ctx) (:value expr))))))

(defn add-arg-type-from-expr
  ([ctx expr] (add-arg-type-from-expr ctx expr (expr->tag ctx expr)))
  ([ctx expr arg-tag]
   (when-let [arg-types (:arg-types ctx)]
     (let [m (meta expr)
           ;; a literal keyword or string arg keeps its value: fn specs like
           ;; assoc's use it to extend a map's :val precisely
           v (when (identical? :token (tag expr))
               (case arg-tag
                 :keyword (when (utils/keyword-node? expr) (map-key ctx expr))
                 :string (utils/string-from-token expr)
                 nil))
           guard (when-let [g (:guard ctx)]
                   ;; only a direct argument of the guarded expression
                   (when (and (identical? :token (tag expr))
                              (= (:sym g) (:value expr))
                              (== (inc (:depth g)) (count (:callstack ctx))))
                     g))
           declared (when guard (:tag (get (:bindings ctx) (:sym guard))))]
       (swap! arg-types conj (when arg-tag
                               (cond-> {:tag arg-tag
                                        :row (:row m)
                                        :col (:col m)
                                        :end-row (:end-row m)
                                        :end-col (:end-col m)}
                                 (some? v) (assoc :value v)
                                 (primitive-local? ctx expr) (assoc :primitive true)
                                 ;; a declared tag that is not a keyword may prove more than the guard
                                 (and guard (or (nil? declared) (keyword? declared)))
                                 (assoc :guard guard :declared declared))))))))

(defn add-arg-type-from-call [ctx call expr]
  (when-let [arg-types (:arg-types ctx)]
    (swap! arg-types conj (when-let [r (ret-tag-from-call ctx call expr)]
                            ;; an entry is {:tag .. :row ..}: a deferred
                            ;; {:call ..} or {:usage ..} marker sits under
                            ;; :tag, never at the top level
                            (cond-> {:tag (or (:tag r) r)
                                     :row (:row call)
                                     :col (:col call)
                                     :end-row (:end-row call)
                                     :end-col (:end-col call)}
                              (primitive-coercion? call) (assoc :primitive true))))))

(defn add-arg-type-from-usage [ctx usage expr]
  (when-let [arg-types (:arg-types ctx)]
    (swap! arg-types conj (when-let [r (tag-from-usage ctx usage expr)]
                            {:tag (or (:tag r) r)
                             :row (:row usage)
                             :col (:col usage)
                             :end-row (:end-row usage)
                             :end-col (:end-col usage)}))))

(defn args-spec-from-arities [arities arity]
  (when-let [ca (called-arity arities arity)]
    (when-let [s (:args ca)]
      (vec s))))

(defn spec-args
  "Positional expected-type spec vector for a call to `called-ns`/`called-name`
  at `arity`, from a user-configured or built-in spec. Nil when no spec is
  known. Used for backward parameter-type inference."
  [config called-ns called-name arity]
  (when-let [spec (or (config/type-mismatch-config config called-ns called-name)
                      (get (get built-in-specs called-ns) called-name))]
    (when-let [a (:arities spec)]
      (args-spec-from-arities a arity))))

(defn spec-at
  "Positional spec for argument `idx`, where a {:op :rest} entry covers all
  remaining positions."
  [specs idx]
  (loop [i 0
         ss (seq specs)]
    (when-let [s (first ss)]
      (if (and (map? s) (identical? :rest (:op s)))
        (:spec s)
        (if (== i idx)
          s
          (recur (inc i) (rest ss)))))))

(defn desugar-nilable
  "A nilable keyword spec is sugar for a union with :nil. A union that would
  contain :any simplifies to :any."
  [s]
  (cond (and (keyword? s) (nilable? s))
        (let [k (unnil s)]
          (if (identical? :any k)
            :any
            ;; hash-set, the halves coincide for :nilable/nil
            (hash-set :nil k)))
        (and (set? s) (contains? s :any)) :any
        :else s))

(defn constraining-spec?
  "Returns true if spec s constrains a param.
  s constrains if it is a set, a :keys map, or a keyword other than :any."
  [s]
  (if (map? s)
    (identical? :keys (:op s))
    (or (set? s)
        (and (keyword? s) (not (identical? :any s))))))

(defn record-constraint!
  "Records constraint s for param binding b.
  In the param's own fn, adds s to the param's constraints.
  In a nested fn, adds s to the nested fn's pending constraints in
  (:pending-infers ctx).
  Records nothing if a conditional was crossed since the param's fn entry."
  [ctx infers b s]
  (when-let [{:keys [param-infer branch-mark fn-mark]} (get infers b)]
    (when (== branch-mark (:branch-count ctx 0))
      (let [depth (:fn-depth ctx 0)]
        (cond (== depth fn-mark)
              (swap! param-infer update b (fnil conj #{}) s)
              (> depth fn-mark)
              (when-let [sink (:pending-infers ctx)]
                (swap! sink update b (fnil conj #{}) s)))))))

(defn activate-pending!
  "Records the pending constraints of a nested fn at a call of that fn.
  Each constraint is recorded with record-constraint! in the ctx of the
  call."
  [ctx pending]
  (when-let [infers (:param-infers ctx)]
    (doseq [[b ss] pending
            s ss]
      (record-constraint! ctx infers b s))))

(defn infer-local-usage!
  "Records a constraint for param binding b, passed as argument idx to a
  call of called-ns/called-name with arity arity.
  The constraint is the callee's spec for that argument.
  For a user fn without a spec, it is an :arg-spec-of map that names the
  callee argument.
  Records nothing if a conditional was crossed since the param's fn entry."
  [ctx [called-ns called-name arity] infers b idx]
  (when-let [{:keys [branch-mark]} (get infers b)]
    ;; equal counts mean no conditional was crossed since the param's fn entry
    (when (== branch-mark (:branch-count ctx 0))
      (when-let [s (if-let [specs (spec-args (:config ctx) called-ns called-name arity)]
                     (let [s (spec-at specs idx)]
                       (when (constraining-spec? s)
                         (desugar-nilable s)))
                     (when-not (utils/one-of called-ns [clojure.core cljs.core])
                       {:op :arg-spec-of
                        :ns called-ns
                        :name called-name
                        :arity arity
                        :arg-idx idx
                        :lang (:lang ctx)
                        :base-lang (:base-lang ctx)}))]
        (record-constraint! ctx infers b s)))))

(defn is-a?
  "Provable subtype check: every value of tag `a` is also of tag `b`."
  [a b]
  (or (identical? a b)
      (contains? (get is-a-relations a) b)))

(defn any-spec?
  "A spec satisfied by every value: :any or a union containing it."
  [s]
  (or (identical? :any s)
      (and (set? s) (contains? s :any))))

(defn intersect
  "Intersects specs `a` and `b`, keywords or union sets: the most specific
  union satisfying both, as the maximal named types implying each side. The
  dual of `union-type`. Returns a keyword, a set, or nil when nothing
  satisfies both. nil `a` means no evidence yet."
  [a b]
  (cond
    (nil? a) b
    ;; an any spec constrains nothing. Not all named types are related to
    ;; :any in is-a-relations, so the lattice scan would wrongly conflict
    (and (any-spec? a) (any-spec? b)) :any
    (any-spec? a) b
    (any-spec? b) a
    :else
    (let [as (if (set? a) a #{a})
          bs (if (set? b) b #{b})
          covers? (fn [t union] (some #(is-a? t %) union))
          ;; every named type that satisfies both unions: input members alone
          ;; miss types that imply both without being listed in either, e.g.
          ;; :vector when intersecting get's union with :seqable
          common (into #{} (filter (fn [t]
                                     (and (not (identical? :any t))
                                          (covers? t as)
                                          (covers? t bs))))
                       known-types)
          ;; keep the maximal elements, subsumed members add nothing
          maximal (into #{} (remove (fn [t]
                                      (some #(and (not (identical? t %)) (is-a? t %))
                                            common)))
                        common)]
      (case (count maximal)
        0 nil
        1 (first maximal)
        maximal))))

(defn intersect-all
  "Intersects a constraint vector to one spec, nil on conflict."
  [ts]
  (reduce (fn [acc t]
            (or (intersect acc t) (reduced nil)))
          nil ts))

(defn tag-matches?
  "Whether a value of tag `t` satisfies keyword-or-union spec `s`."
  [t s]
  (if (set? s)
    (some #(match? t %) s)
    (match? t s)))

(defn merge-inferred-arg-tags
  "Fills in arg specs for params from their collected constraints: keyword and
  union-set constraints intersect to the most specific union, a conflict proves
  nothing, and constraints with deferred or map-shaped members are stored as
  {:op :and :specs ..}, resolved when the cache is synced, see
  resolve-types. A single {:op :keys} constraint passes through
  verbatim. A map-destructured binding descriptor, carrying a :key, has its
  constraints become the value type of that key in the param's {:op :keys}
  spec: under :req when the spec excludes nil and the key has no :or default,
  the key is proven required since its absence crashes the body, otherwise
  under :opt, next to any required keys the destructuring itself established."
  [simple-params param-infer arg-tags]
  (reduce (fn [tags {i :idx b :binding k :key defaulted :defaulted :as descriptor}]
            (let [ts (get @param-infer b)
                  ;; nil and false are valid map keys, a keyed descriptor is
                  ;; recognized by the presence of :key, not its value
                  keyed? (contains? descriptor :key)]
              (if (seq ts)
                (if keyed?
                  (if-let [spec (when (not-any? map? ts)
                                  (intersect-all ts))]
                    (update tags i (fn [cur]
                                     (let [slot (if (and (map? cur) (identical? :keys (:op cur)))
                                                  cur
                                                  ;; destructuring nil-punts, so nil
                                                  ;; stays a legal argument when no
                                                  ;; key is required
                                                  {:op :keys :nilable true})]
                                       (if (and (not defaulted) (not (tag-matches? :nil spec)))
                                         (-> slot
                                             (assoc-in [:req k] spec)
                                             (dissoc :nilable))
                                         (assoc-in slot [:opt k] spec)))))
                    tags)
                  (cond
                    (not-any? map? ts)
                    (assoc tags i (intersect-all ts))
                    (and (= 1 (count ts))
                         (identical? :keys (:op (first ts))))
                    (assoc tags i (first ts))
                    :else
                    (assoc tags i {:op :and :specs ts :id (gensym)})))
                tags)))
          (vec arg-tags)
          simple-params))

(defn inferred-and? [s]
  (and (map? s) (identical? :and (:op s))))

(defn arg-spec-key [c]
  [(:base-lang c) (:lang c) (:ns c) (:name c) (:arity c) (:arg-idx c)])

(defn deferred? [c]
  (and (map? c) (identical? :arg-spec-of (:op c))))

(defn callee-arg-spec
  "Returns the spec of the callee arg that constraint c points to, via the
  callee's :args in idacs, or nil if the callee or its spec is unknown. An
  inferred spec is returned unresolved."
  [idacs c]
  (when-let [called-fn (utils/resolve-call* idacs c (:ns c) (:name c))]
    (when-let [s (args-spec-from-arities (:arities called-fn) (:arity c))]
      (let [s (get s (:arg-idx c))]
        (cond (keyword? s) (desugar-nilable s)
              (set? s) s
              (and (map? s) (identical? :keys (:op s))) s
              (inferred-and? s) s)))))

(defn intersect-specs
  "Intersects the specs in ts, skipping nil, or returns ::conflict if they
  conflict. Stops at the first conflict."
  [ts]
  (reduce (fn [acc t]
            (if t
              (or (intersect acc t)
                  (reduced ::conflict))
              acc))
          nil ts))

(defn constraint-specs
  "Returns the spec of each constraint in specs. A deferred constraint
  counts as (deferred-value c), any other map as nil."
  [specs deferred-value]
  (map (fn [c]
         (cond (keyword? c) c
               (set? c) c
               (deferred? c) (deferred-value c)))
       specs))

(defn new-memo []
  (volatile! {:next-index 0 :index {} :low {} :stack [] :on-stack #{}
              :specs {} :results {} :ids {}}))

(defn node-key
  "Returns the key of deferred constraint c in memo state m.
  The key is the :id of the inferred spec that c refers to, if c was
  resolved before.
  Constraints that refer to the same inferred spec share that key."
  [m c]
  (let [ck (arg-spec-key c)]
    (get (:ids m) ck ck)))

(declare visit!)

(defn visit-edge!
  "Visits the key of deferred constraint c from key k, then lowers the low
  link of k."
  [idacs memo k c]
  (let [m @memo
        ck (node-key m c)]
    (cond
      (contains? (:results m) ck) nil
      (contains? (:on-stack m) ck)
      (vswap! memo update-in [:low k] min (get-in m [:index ck]))
      :else
      (let [s (callee-arg-spec idacs c)]
        (if (inferred-and? s)
          (let [sk (:id s)]
            (vswap! memo assoc-in [:ids ck] sk)
            (cond
              (contains? (:results m) sk) nil
              (contains? (:on-stack m) sk)
              (vswap! memo update-in [:low k] min (get-in m [:index sk]))
              :else
              (do (visit! idacs memo sk s)
                  (let [m @memo]
                    (when-not (contains? (:results m) sk)
                      (vswap! memo update-in [:low k] min (get-in m [:low sk])))))))
          (vswap! memo assoc-in [:results ck] s))))))

(defn visit!
  "Visits key k with inferred spec s in Tarjan's strongly connected
  components algorithm. If k is the root of a component, resolves the keys
  of the component.
  The local spec of a key intersects its concrete constraints with the
  resolved specs of the keys outside the component that it refers to.
  A key with a conflicting local spec resolves to nil.
  The other keys resolve to the intersection of their local specs.
  If that intersection conflicts, each of them resolves to its own local
  spec."
  [idacs memo k s]
  (let [i (:next-index @memo)
        specs (:specs s)]
    (vswap! memo (fn [m]
                   (-> m
                       (update :next-index inc)
                       (assoc-in [:index k] i)
                       (assoc-in [:low k] i)
                       (update :stack conj k)
                       (update :on-stack conj k)
                       (assoc-in [:specs k] specs))))
    (doseq [c specs
            :when (deferred? c)]
      (visit-edge! idacs memo k c))
    (let [m @memo]
      (when (== i (get-in m [:low k]))
        (let [stack (:stack m)
              pos (.indexOf ^java.util.List stack k)
              members (subvec stack pos)
              member? (set members)
              results (:results m)
              outside (fn [c]
                        (let [ck (node-key m c)]
                          (when-not (member? ck)
                            (get results ck))))
              locals (mapv #(intersect-specs
                             (constraint-specs (get-in m [:specs %]) outside))
                           members)
              t (intersect-specs (remove #(identical? ::conflict %) locals))]
          (vswap! memo (fn [m]
                         (-> m
                             (assoc :stack (subvec stack 0 pos))
                             (update :on-stack #(reduce disj % members))
                             (update :results
                                     #(reduce (fn [r [mk local]]
                                                (assoc r mk (cond (identical? ::conflict local) nil
                                                                  (identical? ::conflict t) local
                                                                  :else t)))
                                              % (map vector members locals)))))))))))

(defn resolve-inferred-spec
  "Resolves inferred :args entry s, a map {:op :and :specs ..}, to a concrete
  spec, or nil if nothing is provable.
  A fn and the callers of the fn get the same spec.
  memo is a volatile from new-memo."
  [idacs s memo]
  (let [k (:id s)]
    (when-not (contains? (:results @memo) k)
      (visit! idacs memo k s))
    (get (:results @memo) k)))

(defn trim-trailing-nils
  "Trailing nils check nothing, missing slots neither."
  [v]
  (loop [v v]
    (if (and (pos? (count v)) (nil? (peek v)))
      (recur (pop v))
      v)))

(defn resolve-arity
  "Resolves a cached arity's :ret and inferred :args to concrete specs, then
  normalizes, returning nil when nothing checkable is left. Runs when syncing
  the cache, so both linting and the cache only see the plain spec
  vocabulary, which older versions read fine."
  [idacs memo arity-data]
  (let [ret (:ret arity-data)
        arity-data (if ret
                     (let [t (type-utils/resolve-arg-type idacs ret)]
                       (if (identical? t :any)
                         (dissoc arity-data :ret)
                         (assoc arity-data :ret (type-utils/strip-positions t))))
                     arity-data)
        args (:args arity-data)
        arity-data (if (vector? args)
                     (let [args* (trim-trailing-nils
                                  (if (some inferred-and? args)
                                    (mapv (fn [s]
                                            (if (inferred-and? s)
                                              (resolve-inferred-spec idacs s memo)
                                              s))
                                          args)
                                    args))]
                       (if (empty? args*)
                         ;; nothing proven, dead weight
                         (dissoc arity-data :args)
                         (assoc arity-data :args args*)))
                     arity-data)]
    (type-utils/not-empty-arity arity-data)))

(defn resolve-types
  "Resolves the :ret and inferred :args of every var's arities in `ns-data` in
  one walk, dropping arities and vars left empty. Runs when syncing the
  cache. memo is a volatile from new-memo, shared by the namespaces of one
  sync."
  [idacs memo ns-data]
  (persistent!
   (reduce-kv
    (fn [m k v]
      (assoc! m k
              (if-let [arities (:arities v)]
                (let [new-arities
                      (persistent!
                       (reduce-kv (fn [as arity arity-data]
                                    (if-let [a (resolve-arity idacs memo arity-data)]
                                      (assoc! as arity a)
                                      (dissoc! as arity)))
                                  (transient {})
                                  arities))]
                  (if (seq new-arities)
                    (assoc v :arities new-arities)
                    (dissoc v :arities)))
                v)))
    (transient {})
    ns-data)))

(defn resolve-types-fn
  "Returns a fn of ns-data that calls resolve-types with idacs.
  The calls of the fn share one memo."
  [idacs]
  (let [memo (new-memo)]
    (fn [ns-data]
      (resolve-types idacs memo ns-data))))

(defn tag->label [x]
  (let [label-fn #(or (label %) (name %))
        l (cond (keyword? x) (label-fn x)
                (set? x) (str/join " or " (map label-fn x))
                ;; TODO:
                (map? x) "map")]
    l))

;; nil, false and any keyword are valid map keys, absence needs a sentinel
;; that can never equal a real key
(def ^:private no-key (Object.))

(defn non-match-finding
  ([ctx s arg t] (non-match-finding ctx s arg t no-key))
  ([ctx s arg t k]
   (let [expected-label (tag->label s)
         offending-tag-label (tag->label t)]
     {:filename (:filename ctx)
      :row (:row arg)
      :col (:col arg)
      :end-row (:end-row arg)
      :end-col (:end-col arg)
      :type :type-mismatch
      :message (str "Expected: " expected-label
                    (when (= "true" (System/getenv "CLJ_KONDO_DEV"))
                      (format " (%s)" s))
                    ", received: " offending-tag-label
                    (when (= "true" (System/getenv "CLJ_KONDO_DEV"))
                      (format " (%s)" t))
                    (if (identical? no-key k)
                      "."
                      (str " for key " (pr-str k))))})))

(defn emit-non-match! [ctx s arg t]
  (findings/reg-finding! ctx (non-match-finding ctx s arg t)))

(defn emit-more-input-expected! [ctx call arg]
  (let [expr (or arg call)]
    (findings/reg-finding! ctx
                           {:filename (:filename ctx)
                            :row (:row expr)
                            :col (:col expr)
                            :end-row (:end-row expr)
                            :end-col (:end-col expr)
                            :type :type-mismatch
                            :message "Insufficient input."})))

(defn missing-required-key-finding [ctx arg k]
  {:filename (:filename ctx)
   :row (:row arg)
   :col (:col arg)
   :end-row (:end-row arg)
   :end-col (:end-col arg)
   :type :type-mismatch
   :message (str "Missing required key: " (pr-str k))})

(declare map-findings)

(defn map-types-findings [ctx arg mval spec spec-key required?]
  ;; a statically unknown key could be any of the required keys
  (let [required? (and required? (not (contains? mval ::unknown)))]
    (into []
          (mapcat
           (fn [[k target]]
             (if-let [v (get mval k)]
               (when-let [t (type-utils/resolve-arg-type ctx v)]
                 (if (= :keys (:op target))
                   ;; a position-stripped entry cannot anchor nested findings,
                   ;; fall back to the argument
                   (map-findings ctx target (if (:row v) v arg) t)
                   ;; target may be a union, e.g. an inferred key value spec
                   (when-not (tag-matches? t target)
                     ;; an in-run entry points at the offending value. One resolved
                     ;; through the cache is position-stripped, see strip-positions:
                     ;; report at the argument, naming the key
                     [(if (:row v)
                        (non-match-finding ctx target v t)
                        (non-match-finding ctx target arg t k))])))
               (when required?
                 [(missing-required-key-finding ctx arg k)]))))
          (get spec spec-key))))

(defn map-findings
  "Returns the findings of arg a with tag t against map spec s."
  [ctx s a t]
  (cond (and (:nilable s) (= :nil t))
        nil
        (keyword? t)
        (when-not (match? t :map)
          [(non-match-finding ctx :map a t)])
        (set? t)
        ;; a union fits if one of its members fits, as in match?
        (let [per-member (map (fn [m] [m (map-findings ctx s a m)]) t)]
          (when (every? (comp seq second) per-member)
            (into [] (comp (filter (comp map? first)) (mapcat second) (distinct))
                  per-member)))
        :else
        (when-let [mval (:val t)]
          ;; absence proves a missing key only in a closed map
          (into (map-types-findings ctx a mval s :req (:closed t))
                (map-types-findings ctx a mval s :opt false)))))

(defn lint-map! [ctx s a t]
  (run! #(findings/reg-finding! ctx %) (map-findings ctx s a t)))

(defn implies?
  "Returns true if every value of tag `t` fits spec `s` in `lang`."
  [lang t s]
  (let [fits (fn [spec]
               (or (is-a? t spec)
                   (and (identical? :cljs lang)
                        (contains? (get cljs-is-a-relations t) spec))))]
    (or (fits s)
        (and (nilable? s)
             (or (identical? :nil t)
                 (fits (unnil s)))))))

(defn lint-guard!
  "Registers a :weak-guard finding if arg `a` is a guarded local and its guard does not imply spec `s`.
  `s` is a keyword."
  [ctx call s a]
  (when-let [{t :tag label :label} (:guard a)]
    (let [declared (:declared a)
          proven (cond-> [t]
                   ;; every guard except nil? excludes nil
                   declared (conj (if (identical? :nil t) declared (unnil declared))))
          lang (:lang call)]
      (when-not (or (identical? :any (unnil s))
                    ;; a number spec also takes the other number types at runtime
                    (is-a? (unnil s) :number)
                    (some #(implies? lang % s) proven))
        (findings/reg-finding! (assoc ctx :config (:config call))
                               {:filename (:filename ctx)
                                :row (:row a)
                                :col (:col a)
                                :end-row (:end-row a)
                                :end-col (:end-col a)
                                :type :weak-guard
                                :message (str "Guard checks " (or label (tag->label t))
                                              ", but " (:name call) " expects " (tag->label s) ".")})))))

(defn lint-arg-types
  [ctx {called-ns :ns called-name :name arities :arities :as _called-fn}
   args tags call]
  (try
    (let [config (:config ctx)
          called-ns (or called-ns (:resolved-ns call))
          called-name (or called-name (:name call))
          arity (:arity call)]
      (when-let [args-spec
                 (or
                  (when-let [s (config/type-mismatch-config config called-ns called-name)]
                    (when-let [a (:arities s)]
                      (args-spec-from-arities a arity)))
                  (when-let [s (get-in built-in-specs [called-ns called-name])]
                    (when-let [a (:arities s)]
                      (args-spec-from-arities a arity)))
                  (args-spec-from-arities arities arity))]
        (when (vector? args-spec)
          (loop [check-ctx {}
                 [s & rest-args-spec :as all-specs] args-spec
                 [a & rest-args :as all-args] args
                 [t & rest-tags :as all-tags] tags]
            (let [op (:op s)]
              (cond (and (empty? all-args)
                         (empty? all-specs)) :done
                    op
                    (case op
                      :rest
                      (recur (assoc check-ctx
                                    :rest (:spec s)
                                    :last (:last s))
                             nil
                             all-args
                             all-tags)
                      :keys
                      (do (lint-map! ctx s a t)
                          (recur check-ctx rest-args-spec rest-args rest-tags))
                      ;; an op from a newer version's cache: skip this arg
                      (recur check-ctx rest-args-spec rest-args rest-tags))
                    (nil? s) (cond (seq all-specs)
                                   ;; nil is :any
                                   (recur check-ctx rest-args-spec rest-args rest-tags)
                                   (:rest check-ctx)
                                   (if (seq rest-args)
                                     ;; not the last one
                                     (recur check-ctx [(:rest check-ctx)] all-args all-tags)
                                     ;; the last arg
                                     (recur check-ctx [(some check-ctx [:last :rest])] all-args all-tags)))
                    (vector? s) (recur check-ctx (concat s rest-args-spec) all-args all-tags)
                    (set? s) (do (when-not (some #(match? t %) s)
                                   (emit-non-match! ctx s a t))
                                 (recur check-ctx rest-args-spec rest-args rest-tags))
                    (keyword? s)
                    (cond (empty? all-args) (emit-more-input-expected! ctx call (last args))
                          :else
                          (do (if (match? t s)
                                (lint-guard! ctx call s a)
                                (emit-non-match! ctx s a t))
                              (recur check-ctx rest-args-spec rest-args rest-tags)))))))))
    (catch Exception e
      (if (= "true" (System/getenv "CLJ_KONDO_DEV"))
        (throw e)
        (binding [*out* *err*]
          (println "[clj-kondo]" "WARNING: error while checking types: " (-> e .getClass .getName) (str (.getMessage e))))))))

;;;; Scratch

(comment
  (match? :seqable :vector)
  (match? :map :associative)
  (match? :map :nilable/associative)
  (label :nilable/set))
