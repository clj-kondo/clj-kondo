(ns clj-kondo.bindings-test
  (:require [clj-kondo.test-utils :refer [assert-submaps
                                          assert-submaps2
                                          lint!]]
            [clojure.test :refer [deftest is testing]]
            [missing.test.assertions]))

(deftest unused-binding-test
  (assert-submaps2
   '({:file "<stdin>", :row 1, :col 7, :level :warning, :message "unused binding x"})
   (lint! "(let [x 1])" '{:linters {:unused-binding {:level :warning}}}))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 12,
      :level :warning,
      :message "unused binding x"})
   (lint! "(defn foo [x])"
          '{:linters {:unused-binding {:level :warning}}}))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 15,
      :level :warning,
      :message "unused binding id"})
   (lint! "(let [{:keys [patient/id order/id]} {}] id)"
          '{:linters {:unused-binding {:level :warning}}}))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 14,
      :level :warning,
      :message "unused binding a"}
     {:file "<stdin>",
      :row 1,
      :col 23,
      :level :warning,
      :message "unused default for binding a"})
   (lint! "(fn [{:keys [:a] :or {a 1}}])"
          '{:linters {:unused-binding {:level :warning}}}))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 8,
      :level :warning,
      :message "unused binding x"}
     {:file "<stdin>",
      :row 1,
      :col 12,
      :level :warning,
      :message "unused binding y"})
   (lint! "(loop [x 1 y 2])"
          '{:linters {:unused-binding {:level :warning}}}))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 10,
      :level :warning,
      :message "unused binding x"})
   (lint! "(if-let [x 1] 1 2)"
          '{:linters {:unused-binding {:level :warning}}}))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 11,
      :level :warning,
      :message "unused binding x"})
   (lint! "(if-some [x 1] 1 2)"
          '{:linters {:unused-binding {:level :warning}}}))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 12,
      :level :warning,
      :message "unused binding x"})
   (lint! "(when-let [x 1] 1)"
          '{:linters {:unused-binding {:level :warning}}}))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 13,
      :level :warning,
      :message "unused binding x"})
   (lint! "(when-some [x 1] 1)"
          '{:linters {:unused-binding {:level :warning}}}))
  (assert-submaps2
   '({:file "<stdin>",
      :level :warning,
      :message "unused binding x"})
   (lint! "(for [x []] 1)"
          '{:linters {:unused-binding {:level :warning}}}))
  (assert-submaps2
   '({:file "<stdin>",
      :level :warning,
      :message "unused binding x"})
   (lint! "(doseq [x []] 1)"
          '{:linters {:unused-binding {:level :warning}}}))
  (assert-submaps2
   '({:level :warning,
      :message "unused binding x"}
     {:level :warning,
      :message "unused binding y"})
   (lint! "(with-open [x ? y ?] 1)"
          '{:linters {:unused-binding {:level :warning}}}))
  (assert-submaps2
   '({:level :warning,
      :message "unused binding x"})
   (lint! "(with-local-vars [x 1] 1)"
          '{:linters {:unused-binding {:level :warning}}}))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 7,
      :level :warning,
      :message "unused binding x"}
     {:file "<stdin>",
      :row 1,
      :col 22,
      :level :warning,
      :message "unused binding y"}
     {:file "<stdin>",
      :row 1,
      :col 33,
      :level :error,
      :message "clojure.core/inc is called with 0 args but expects 1"}
     {:file "<stdin>",
      :row 1,
      :col 46,
      :level :error,
      :message "clojure.core/pos? is called with 0 args but expects 1"})
   (lint! "(for [x [] :let [x 1 y x] :when (inc) :while (pos?)] 1)"
          '{:linters {:unused-binding {:level :warning}}}))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 48,
      :level :warning,
      :message "unused binding a"}
     {:file "<stdin>",
      :row 1,
      :col 52,
      :level :warning,
      :message "unused binding b"})
   (lint! "(ns foo (:require [cats.core :as c])) (c/mlet [a 1 b 2])"
          '{:linters {:unused-binding {:level :warning}}
            :lint-as {cats.core/mlet clojure.core/let}}))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 24,
      :level :warning,
      :message "unused binding x"})
   (lint! "(defmacro foo [] (let [x 1] `(inc x)))"
          '{:linters {:unused-binding {:level :warning}}}))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 12,
      :level :warning,
      :message "unused binding x"})
   (lint! "(defn foo [x] (quote x))"
          '{:linters {:unused-binding {:level :warning}}}))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 17,
      :level :warning,
      :message "unused binding variadic"})
   (lint! "(let [{^boolean variadic :variadic?} {}] [])"
          '{:linters {:unused-binding {:level :warning}}}))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 8,
      :level :warning,
      :message "unused binding a"})
   (lint! "#(let [a %])"
          '{:linters {:unused-binding {:level :warning}}}))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 7,
      :level :warning,
      :message "unused binding a"})
   (lint! "(let [a 1] `{:a 'a})"
          '{:linters {:unused-binding {:level :warning}}}))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,:col 36,
      :level :warning,
      :message "unused binding b"})
   (lint! "(defmulti descriptive-multi (fn [a b] a))"
          '{:linters {:unused-binding
                      {:level :warning}}}))
  (is (empty? (lint! "(let [{:keys [:a :b :c]} 1 x 2] (a) b c x)"
                     '{:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "(defn foo [x] x)"
                     '{:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "(defn foo [_x])"
                     '{:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "(fn [{:keys [x] :or {x 1}}] x)"
                     '{:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "#(inc %1)"
                     '{:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "(let [exprs []] (loop [exprs exprs] exprs))"
                     '{:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "(for [f fns :let [children (:children f)]] children)"
                     '{:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "(deftype Foo [] (doseq [[key f] []] (f key)))"
                     '{:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "(defmacro foo [] (let [x 1] `(inc ~x)))"
                     '{:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "(let [[_ _ name] nil]
                        `(cljs.core/let [~name ~e] ~@cb))"
                     '{:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "(defmacro foo [] (let [x 1] `(inc ~@[x])))"
                     '{:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "(defn false-positive-metadata [a b] ^{:key (str a b)} [:other])"
                     '{:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "(doseq [{ts :tests {:keys [then]} :then} nodes]
                        (doseq [test (map :test ts)] test)
                        then)"
                     '{:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "(let [a 1] (cond-> (.getFoo a) (some? y) x))"
                     '{:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "(defmacro foo [] (let [sym 'my-symbol] `(do '~sym)))"
                     '{:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "(let [s 'clojure.string] (require s))"
                     '{:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "(defn f [{:keys [:a :b :c]}] a)"
                     '{:linters {:unused-binding
                                 {:level :warning
                                  :exclude-destructured-keys-in-fn-args true}
                                 :unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(ns problem {:clj-kondo/config {:linters {:unused-binding {:level :off}}}})
(defn f [x] (println))"
                     '{:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "(defmulti descriptive-multi (fn [a b] a))"
                     '{:linters {:unused-binding
                                 {:level :warning
                                  :exclude-defmulti-args true}}}
                     "--lang" "cljc")))
  (is (empty?  (lint! "(let [_x 0 {:keys [a b] :as _c} v]  [a b _x _c])"
                      '{:linters {:used-underscored-binding {:level :off}}})))
  (is (empty? (lint! "(doto (Object.) (.method))"
                     '{:linters {:used-underscored-binding {:level :warning}}})))
  (is (empty? (lint! "(defmulti foo (fn [this x] x))"
                     '{:linters {:unused-binding {:level :warning :exclude-patterns ["this"]}}})))
  (testing "issue 2713: quote-unquote should register binding usage"
    (is (empty? (lint! "(defmacro evaluator [expr]
                         `(fn [& args#]
                            (eval `(~'~expr ~@args#))))"

                       '{:linters {:unused-binding {:level :warning}}})))
    (is (empty? (lint! "(defn foo [location opts]
                         (let [opts' opts]
                           `(load-string* ~location '[clojure.data.json]
                                          `(fn [~'~'s] (clojure.data.json/read-str ~'~'s ~@~@opts')))))"
                       {:linters {:unused-binding {:level :warning}}}))))

  (testing "Should still warn for truly unused bindings"
    (assert-submaps2
     '({:file "<stdin>"
        :row 1
        :col 27
        :level :warning
        :message "unused binding unused"})
     (lint! "(defmacro partially-used [unused used] `(println ('~used)))"
            '{:linters {:unused-binding {:level :warning}}}))))



(deftest unused-destructuring-default-test
  (doseq [input ["(let [{:keys [:i] :or {i 2}} {}])"
                 "(let [{:keys [:i] :or {:i 2}} {}])"
                 "(let [{:or {i 2} :keys [:i]} {}])"
                 "(let [{:keys [:i :j] :or {i 2 j 3}} {}] j)"]]
    (assert-submaps '({:file "<stdin>"
                       :row 1
                       :level :warning
                       :message "unused binding i"}
                      {:file "<stdin>"
                       :row 1
                       :level :warning
                       :message "unused default for binding i"})
                    (lint! input
                           '{:linters
                             {:unused-binding {:level :warning}}})))
  (testing "finding points at the symbol of the default"
    (assert-submaps2 '({:file "<stdin>"
                        :row 1
                        :col 15
                        :level :warning
                        :message "unused binding i"}
                       {:file "<stdin>"
                        :row 1
                        :col 24
                        :level :warning
                        :message "unused default for binding i"})
                     (lint! "(let [{:keys [:i] :or {i 2}} {}] nil)"
                            '{:linters
                              {:unused-binding {:level :warning}}})))
  (testing "respects :exclude-destructured-keys-in-fn-args setting "
    (is (empty? (lint! "(defn f [{:keys [:a] :or {a 1}}] nil)"
                       '{:linters {:unused-binding
                                   {:level :warning
                                    :exclude-destructured-keys-in-fn-args true}}}))))
  (testing "respects :exclude-destructured-as "
    (is (empty? (lint! "(defn f [{:keys [:a] :as config}] a)"
                       '{:linters {:unused-binding
                                   {:level :warning
                                    :exclude-destructured-as true}}})))
    (is (empty? (lint! "(defn f [[a :as config]] a)"
                       '{:linters {:unused-binding
                                   {:level :warning
                                    :exclude-destructured-as true}}})))
    (testing "still shows unused bindings not in as "
      (assert-submaps2 '({:file "<stdin>"
                          :row 1
                          :col 18
                          :level :warning
                          :message "unused binding a"})
                       (lint! "(defn f [{:keys [:a] :as config}] nil)"
                              '{:linters {:unused-binding
                                          {:level :warning
                                           :exclude-destructured-as true}}}))
      (assert-submaps2 '({:file "<stdin>"
                          :row 1
                          :col 18
                          :level :warning
                          :message "unused binding a"})
                       (lint! "(defn f [{:keys [:a] :as config}] config)"
                              '{:linters {:unused-binding
                                          {:level :warning
                                           :exclude-destructured-as true}}}))
      (assert-submaps2 '({:file "<stdin>"
                          :row 1
                          :col 10
                          :level :warning
                          :message "unused binding x"}
                         {:file "<stdin>"
                          :row 1
                          :col 12
                          :level :warning
                          :message "unused binding y"}
                         {:file "<stdin>"
                          :row 1
                          :col 14
                          :level :warning
                          :message "unused binding z"}
                         {:file "<stdin>"
                          :row 1
                          :col 24
                          :level :warning
                          :message "unused binding a"})
                       (lint! "(defn f [x y z {:keys [:a] :as g}] g)"
                              '{:linters {:unused-binding
                                          {:level :warning
                                           :exclude-destructured-as true}}})))))


(deftest select-destructuring-test
  (testing ":select binds a name (Clojure 1.13)"
    (is (empty? (lint! "(let [{:keys [a b] :select m} {:a 1 :b 2}] [a b m])"
                       '{:linters {:unused-binding {:level :warning}
                                   :unresolved-symbol {:level :error}}}))))
  (testing "unused :select binding"
    (assert-submaps2 '({:file "<stdin>"
                        :row 1
                        :col 26
                        :level :warning
                        :message "unused binding m"})
                     (lint! "(let [{:keys [a] :select m} {}] a)"
                            '{:linters {:unused-binding {:level :warning}}})))
  (testing "only exact :select, :as and :or keywords are directives"
    (assert-submaps2 '({:file "<stdin>"
                        :row 1
                        :level :error
                        :message "Unresolved symbol: m1"}
                       {:file "<stdin>"
                        :row 2
                        :level :error
                        :message "Unresolved symbol: m2"}
                       {:file "<stdin>"
                        :row 3
                        :level :error
                        :message "Unresolved symbol: m3"}
                       {:file "<stdin>"
                        :row 4
                        :level :error
                        :message "Unresolved symbol: m4"}
                       {:file "<stdin>"
                        :row 5
                        :level :error
                        :message "Unresolved symbol: m5"}
                       {:file "<stdin>"
                        :row 6
                        :level :error
                        :message "Unresolved symbol: m6"})
                     (lint! "(let [{:person/select m1} {}] m1)
(let [{::select m2} {}] m2)
(let [#:person{:keys [id] :select m3} {}] [id m3])
(let [{:person/as m4} {}] m4)
(let [{::as m5} {}] m5)
(let [#:person{:keys [id2] :as m6} {}] [id2 m6])"
                            '{:linters {:unresolved-symbol {:level :error}}}))
    (testing "qualified :or is not a defaults directive"
      (is (empty? (lint! "(let [{:keys [a] ::or {b 1}} {}] a)"
                         '{:linters {:unresolved-symbol {:level :error}
                                     :unused-binding {:level :warning}}}))))
    (testing "a plain map nested in a namespaced map can use :select"
      (is (empty? (lint! "(let [#:person{{:keys [b] :select m} :sub} {}] [b m])"
                         '{:linters {:unresolved-symbol {:level :error}
                                     :unused-binding {:level :warning}}}))))))

(def type-config
  '{:linters {:type-mismatch {:level :error}
              :unused-binding {:level :warning}}})

(deftest all-destructuring-test
  (testing ":all binds a name (Clojure 1.13)"
    (is (empty? (lint! "(let [{:keys [amount] :or {amount 0} :all data} {}] [amount data])"
                       '{:linters {:unused-binding {:level :warning}
                                   :unresolved-symbol {:level :error}}}))))
  (testing "nested :all"
    (is (empty? (lint! "(let [{{:keys [amount] :or {amount 0} :all child} :child :all data} {}] [amount child data])"
                       '{:linters {:unused-binding {:level :warning}
                                   :unresolved-symbol {:level :error}}}))))
  (testing ":all includes the :or defaults, also from nested maps"
    (is (empty? (lint! "(let [{:keys [amount] :or {amount 0} :all data} {}] [amount (inc (:amount data))])"
                       type-config)))
    (is (empty? (lint! "(let [{{:keys [x] :or {x 1} :all child} :child :all data} {:child {}}] [x child (inc (:x (:child data)))])"
                       type-config))))
  (testing "a key that :all adds has the type of its default"
    (assert-submaps2 '({:row 1 :level :error
                        :message "Expected: string, received: natural integer."})
                     (lint! "(let [{:keys [amount] :or {amount 0} :all data} {}] [amount (subs (:amount data) 1)])"
                            type-config))
    (testing "a default given as a literal key types its key too"
      (assert-submaps2 '({:row 1 :level :error
                          :message "Expected: string, received: natural integer."})
                       (lint! "(let [{:keys [amount] :or {:amount 0} :all data} {}] [amount (subs (:amount data) 1)])"
                              type-config)))
    (testing "a key after & takes a default without binding a name"
      (assert-submaps2 '({:row 1 :level :error
                          :message "Expected: number, received: boolean."})
                       (lint! "(let [{:keys [& :rebilling] :or {:rebilling false} :all data} {}] (inc (:rebilling data)))"
                              type-config)))
    (testing "a binding name and a symbol key are different keys"
      (is (empty? (lint! "(let [{:keys [x] y 'x :or {x 1 'x \"s\"} :all m} {}] [x y (inc (:x m))])"
                         type-config))))
    (testing "a nested :all keeps the defaults of its own form"
      (assert-submaps2 '({:row 1 :level :error
                          :message "Expected: string, received: positive integer."})
                       (lint! "(let [{{:keys [x] :or {x 1} :all child} :child} {:child {}}] [x (subs (:x child) 1)])"
                              type-config))))
  (testing ":all keeps the keys of the init, a default does not add the rest"
    (assert-submaps2 '({:row 1 :level :error
                        :message "Expected: number, received: nil."})
                     (lint! "(let [{:keys [a] :all data} {:a 1}] [a (inc (:b data))])"
                            type-config))
    (assert-submaps2 '({:row 1 :level :error
                        :message "Expected: number, received: nil."})
                     (lint! "(let [{:keys [amount] :or {amount 0} :all data} {}] [amount (inc (:b data))])"
                            type-config))
    (testing "a nil default adds its key with a nil value"
      (assert-submaps2 '({:row 1 :level :error
                          :message "Expected: number, received: nil."})
                       (lint! "(let [{:keys [amount] :or {amount nil} :all data} {}] [amount (inc (:amount data))])"
                              type-config))))
  (testing "an init whose keys are not known does not warn"
    (is (empty? (lint! "(ns foo) (defn f [] {:x 1}) (defn g [] (let [{:keys [amount] :or {amount 0} :all data} (f)] [amount (inc (:amount data))]))"
                       type-config))))
  (testing "unused :all binding"
    (assert-submaps2 '({:file "<stdin>"
                        :row 1
                        :col 23
                        :level :warning
                        :message "unused binding data"})
                     (lint! "(let [{:keys [a] :all data} {}] a)"
                            '{:linters {:unused-binding {:level :warning}}})))
  (testing ":exclude-destructured-as also covers :all"
    (is (empty? (lint! "(defn f [{:keys [a] :all data}] a)"
                       '{:linters {:unused-binding
                                   {:level :warning
                                    :exclude-destructured-as true}}}))))
  (testing "only the exact :all keyword is a directive"
    (assert-submaps2 '({:file "<stdin>"
                        :row 1
                        :level :error
                        :message "Unresolved symbol: m1"}
                       {:file "<stdin>"
                        :row 2
                        :level :error
                        :message "Unresolved symbol: m2"}
                       {:file "<stdin>"
                        :row 3
                        :level :error
                        :message "Unresolved symbol: m3"})
                     (lint! "(let [{:person/all m1} {}] m1)
(let [{::all m2} {}] m2)
(let [#:person{:keys [id] :all m3} {}] [id m3])"
                            '{:linters {:unresolved-symbol {:level :error}}}))))

(deftest excess-destructuring-test
  (testing ":excess binds a name"
    (is (empty? (lint! "(let [{:keys [a] :excess ex} {}] [a ex])"
                       '{:linters {:unused-binding {:level :warning}
                                   :unresolved-symbol {:level :error}}}))))
  (testing ":excess binds a map or nil"
    (assert-submaps2 '({:row 1 :level :error
                        :message "Expected: number, received: map or nil."})
                     (lint! "(let [{:keys [a] :excess ex} {}] [a (inc ex)])"
                            type-config)))
  (testing "an unused :excess binding warns"
    (assert-submaps2 '({:file "<stdin>" :row 1 :col 26 :level :warning
                        :message "unused binding ex"})
                     (lint! "(let [{:keys [a] :excess ex} {}] a)"
                            '{:linters {:unused-binding {:level :warning}}})))
  (testing "only the exact :excess keyword is a directive"
    (assert-submaps2 '({:file "<stdin>" :level :error
                        :message "Unresolved symbol: ex"})
                     (lint! "(let [{::excess ex} {}] ex)"
                            '{:linters {:unresolved-symbol {:level :error}}}))))

(deftest missing-destructuring-test
  (testing ":missing binds a name"
    (is (empty? (lint! "(let [{:keys! [a] :missing m} {}] [a m])"
                       '{:linters {:unused-binding {:level :warning}
                                   :unresolved-symbol {:level :error}}}))))
  (testing ":missing binds a map or nil"
    (assert-submaps2 '({:row 1 :level :error
                        :message "Expected: number, received: map or nil."})
                     (lint! "(let [{:keys! [a] :missing m} {}] [a (inc m)])"
                            type-config)))
  (testing ":missing makes :keys! keys optional for callers"
    (assert-submaps2 '({:row 1 :level :error :message "Missing required key: :a"})
                     (lint! "(defn f [{:keys! [a]}] a) (f {})" type-config))
    (is (empty? (lint! "(defn f [{:keys! [a] :missing m}] [a m]) (f {})" type-config)))
    (is (empty? (lint! "(defn f [{:keys! [& :a] :missing m}] m) (f {})" type-config))))
  (testing "a key used unconditionally under :missing is still required"
    (assert-submaps2 '({:row 1 :level :error :message "Missing required key: :a"})
                     (lint! "(defn f [{:keys! [a] :missing m}] [(inc a) m]) (f {})"
                            type-config)))
  (testing ":missing still rejects a default for a required key"
    (assert-submaps2
     '({:file "<stdin>", :level :error,
        :message "Can't supply default value for required binding: x"})
     (lint! "(let [{:keys! [x] :or {x 1} :missing m} {}] [x m])"))))

(deftest required-keys-in-let-init-test
  (testing ":keys! keys are required in a let init, issue #3038"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 20, :level :error,
        :message "Missing required key: :x"})
     (lint! "(let [{:keys! [x]} {:y 1}] x)" type-config))
    (is (empty? (lint! "(let [{:keys! [x]} {:x 1}] x)" type-config)))
    (is (empty? (lint! "(let [{:keys! [x] :missing m} {:y 1}] [x m])" type-config))))
  (testing ":req! keys are required in a let init, issue #3038"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 22, :level :error,
        :message "Missing required key: :x"})
     (lint! "(let [{:req! {a :x}} {:xx 1}] a)" type-config)))
  (testing "nested required keys are checked in a let init"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 42, :level :error,
        :message "Missing required key: :id"})
     (lint! "(let [{{:keys! [id]} :payload} {:payload {}}] id)" type-config)))
  (testing "a local, call, var or union as let init is checked"
    (doseq [[code col] [["(let [m {:y 1} {:keys! [x]} m] x)" 29]
                        ["(defn g [] {:y 1}) (let [{:keys! [x]} (g)] x)" 39]
                        ["(let [{:keys! [x]} (assoc {:y 1} :z 1)] x)" 20]
                        ["(def g {:y 1}) (let [{:keys! [x]} g] x)" 35]
                        ["(defn h [c] (let [{:keys! [x]} (if c {:y 1} {:z 1})] x))" 32]]]
      (testing code
        (assert-submaps2
         [{:file "<stdin>", :row 1, :col col, :level :error,
           :message "Missing required key: :x"}]
         (lint! code type-config)))))
  (testing "a present or unknown key in a let init is valid"
    (doseq [code ["(defn g [] {:x 1}) (let [{:keys! [x]} (g)] x)"
                  "(def g {:x 1}) (let [{:keys! [x]} g] x)"
                  "(declare g) (let [{:keys! [x]} (g)] x)"
                  "(declare g) (let [{:keys! [x]} g] x)"
                  "(let [#:foo{:keys! [x]} {:foo/x 1}] x)"
                  "(defn h [m] (let [{:keys! [x]} m] x))"
                  "(defn h [k] (let [{:keys! [x]} {k 1}] x))"
                  "(defn h [c] (let [{:keys! [x]} (if c {:x 1} {:y 1})] x))"
                  "(defn h [c] (let [{:keys! [x]} (when c {:x 1})] x))"]]
      (testing code
        (is (empty? (lint! code type-config))))))
  (testing "a missing let init reports only the uneven binding vector"
    (doseq [code ["(let [{:keys! [x] b :b}] [x b])"
                  "(let [{:req! {a :x}}] a)"
                  "(let [{:keys! [x] :keys [y] :or {y 1}}] [x y])"]]
      (testing code
        (assert-submaps2
         '({:file "<stdin>", :row 1, :col 6, :level :error,
            :message "let binding vector requires even number of forms"})
         (lint! code type-config)))))
  (testing "the type of a lookup key is not the type of the let init"
    (is (not-any? #(re-find #"Expected: map" (:message %))
                  (lint! "(defn h [m] (let [{:keys! [x] b :b} (\"a\" m)] [x b]))"
                         type-config))))
  (testing "a non-map let init is reported"
    (doseq [[init received] [["nil" "nil"] ["[1 2]" "vector"] ["\"s\"" "string"]]]
      (testing init
        (assert-submaps2
         [{:file "<stdin>", :row 1, :col 20, :level :error,
           :message (str "Expected: map, received: " received ".")}]
         (lint! (format "(let [{:keys! [x]} %s] x)" init) type-config))))))

(deftest destructured-seq-test
  (testing "map destructuring accepts a list"
    (doseq [code ["(let [{:keys! [x]} (list :x 1)] x)"
                  "(let [{:keys! [x]} '(:x 1)] x)"
                  "(let [{{:keys! [id]} :payload} {:payload '(:id 1)}] id)"
                  "(defn f [{:keys! [x]}] x) (f (list :x 1))"
                  "(defn f [{:keys [x]}] (inc x)) (f (list :x 1))"]]
      (testing code
        (is (empty? (lint! code type-config))))))
  (testing "a configured :keys spec rejects a list"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 31, :level :error,
        :message "Expected: map, received: list."})
     (lint! "(ns foo) (defn f [m] m) (f    (list :a 1))"
            (assoc-in type-config [:linters :type-mismatch :namespaces]
                      '{foo {f {:arities {1 {:args [{:op :keys :req {:a :any}}]}}}}})))))

(deftest selector-test
  (testing "selector binds nothing"
    (is (empty? (lint! "(selector {:keys [a b & :c] :keys! [d] :or {:c 1} :select s})"
                       '{:linters {:unused-binding {:level :warning}
                                   :unresolved-symbol {:level :error}}})))
    (is (empty? (lint! "(selector {{aa :aa :select nest-sel} :nested x ::x :select _ :missing _ :all _ :excess _})"
                       '{:linters {:unused-binding {:level :warning}
                                   :unresolved-symbol {:level :error}}})))
    (assert-submaps2 '({:file "<stdin>" :level :error :message "Unresolved symbol: s"})
                     (lint! "(do (selector {:keys [a] :select s}) s)"
                            '{:linters {:unresolved-symbol {:level :error}}})))
  (testing ":or defaults are analyzed"
    (assert-submaps2 '({:file "<stdin>" :level :error :message "Unresolved symbol: y"})
                     (lint! "(selector {:keys [a] :or {a y} :all m})"
                            '{:linters {:unresolved-symbol {:level :error}}})))
  (testing "selector returns a fn"
    (assert-submaps2 '({:row 1 :level :error
                        :message "Expected: number, received: function."})
                     (lint! "(inc (selector {:keys [a] :all m}))" type-config)))
  (testing "selector without a directive warns"
    (doseq [snippet ["(selector {:keys [a b]})"
                     "(selector {})"
                     "(selector #:foo{:keys [a] :select s})"]]
      (assert-submaps2
       '({:file "<stdin>" :level :error
          :message "selector form must contain at least one of :select :all :missing :excess"})
       (lint! snippet))))
  (testing "selector of a non-map warns"
    (assert-submaps2
     '({:file "<stdin>" :level :error
        :message "selector expects a map destructuring form"})
     (lint! "(def x {}) (selector x)"))))

(deftest used-underscored-binding-test
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 7,
      :level :warning,
      :message "Used binding is marked as unused: _x"}
     {:file "<stdin>",
      :row 1,
      :col 29,
      :level :warning,
      :message "Used binding is marked as unused: _c"})
   (lint! "(let [_x 0 {:keys [a b] :as _c} v]  [a b _x _c])"
          '{:linters {:used-underscored-binding {:level :warning}}}))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 7,
      :level :warning,
      :message "Used binding is marked as unused: _"})
   (lint! "(let [_ 1] _)"
          '{:linters {:used-underscored-binding {:level :warning}}}))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 7,
      :level :warning,
      :message "Used binding is marked as unused: _x"})
   (lint! "(let [_x 0 {:keys [a _bar] :as _c} v]  [a _bar _x _c])"
          '{:linters {:used-underscored-binding {:level :warning
                                                 :exclude [_c "^_b.*$"]}}}))
  (is (empty?  (lint! "(let [_x 0 {:keys [a b] :as _c} v]  [a b _x _c])"
                      '{:linters {:used-underscored-binding {:level :off}}})))
  (is (empty? (lint! "(doto (Object.) (.method))"
                     '{:linters {:used-underscored-binding {:level :warning}}}))))

(deftest issue-2046-test
  (assert-submaps2
   '({:file "<stdin>", :row 1, :col 26, :level :error, :message "duplicate key :or"})
   (lint! "(let [{:keys [_x] :or {} :or {}} nil])")))

(deftest issue-2747-test
  (testing "Gensym bindings in nested syntax quotes should not cause unresolved symbol errors"
    (is (empty? (lint! "(defmacro def-some-macro [] `(defmacro ~'some-macro [x#] `(list ~x#)))"
                       {:linters {:unresolved-symbol {:level :error}}})))
    (is (empty? (lint! "(defmacro outer [] `(defmacro ~'inner [a# b#] `(+ ~a# ~b#)))"
                       {:linters {:unresolved-symbol {:level :error}}})))))

(deftest required-keys-destructuring-test
  (testing ":keys! binds names before &"
    (is (empty? (lint! "(defn foo [{:keys! [x y]}] (+ x y))"
                       '{:linters {:unresolved-symbol {:level :error}
                                   :unused-binding {:level :warning}}})))
    (is (empty? (lint! "(let [{:syms! [x]} {}] x)"
                       '{:linters {:unresolved-symbol {:level :error}}})))
    (is (empty? (lint! "(let [{:strs! [x]} {}] x)"
                       '{:linters {:unresolved-symbol {:level :error}}})))
    (is (empty? (lint! "(let [{:person/keys! [x]} {}] x)"
                       '{:linters {:unresolved-symbol {:level :error}}})))
    (is (empty? (lint! "(ns foo) (let [{::keys! [x]} {}] x)"
                       '{:linters {:unresolved-symbol {:level :error}}})))
    (is (empty? (lint! "(let [{:keys! [:x :y/z person/name]} {}] [x z name])"
                       '{:linters {:unresolved-symbol {:level :error}}}))))
  (testing "a key after & is required as written, issue #2935"
    (is (empty? (lint! "(defn f [{:strs! [& :foo]}] :ran) (f {:foo 1})"
                       '{:linters {:type-mismatch {:level :error}}})))
    (assert-submaps2
     '({:file "<stdin>", :level :error, :message "Missing required key: :foo"})
     (lint! "(defn f [{:strs! [& :foo]}] :ran) (f {})"
            '{:linters {:type-mismatch {:level :error}}}))
    (is (empty? (lint! "(defn h [{:keys! [& \"raw\"]}] :ran) (h {\"raw\" 1})"
                       '{:linters {:type-mismatch {:level :error}}}))))
  (testing ":foo/keys! qualifies a simple keyword after &"
    (assert-submaps2
     '({:file "<stdin>", :level :error, :message "Missing required key: :foo/quux"})
     (lint! "(defn f [{:foo/keys! [bar & :quux]}] bar) (f {:foo/bar 1 :quux 2})"
            '{:linters {:type-mismatch {:level :error}}}))
    (is (empty? (lint! "(defn f [{:foo/keys! [bar & :quux]}] bar) (f {:foo/bar 1 :foo/quux 2})"
                       '{:linters {:type-mismatch {:level :error}}})))
    (assert-submaps2
     '({:file "<stdin>", :level :error, :message "Missing required key: :x/quux"})
     (lint! "(ns x) (defn f [{::keys! [& :quux]}] 1) (f {:quux 2})"
            '{:linters {:type-mismatch {:level :error}}})))
  (testing ":foo/keys! keeps a qualified keyword after &"
    (assert-submaps2
     '({:file "<stdin>", :level :error, :message "Missing required key: :bar/quux"})
     (lint! "(defn f [{:foo/keys! [& :bar/quux]}] 1) (f {:foo/quux 2})"
            '{:linters {:type-mismatch {:level :error}}})))
  (testing ":foo/syms! keeps a keyword after &"
    (assert-submaps2
     '({:file "<stdin>", :level :error, :message "Missing required key: :quux"})
     (lint! "(defn f [{:foo/syms! [& :quux]}] 1) (f {})"
            '{:linters {:type-mismatch {:level :error}}})))
  (testing ":or addresses :foo/quux for :quux after & in :foo/keys"
    (is (empty? (lint! "(defn f [{:foo/keys [a & :quux] :or {:foo/quux 1}}] a)"
                       '{:linters {:unused-binding {:level :warning}}})))
    (assert-submaps2
     '({:file "<stdin>", :level :warning, :message ":quux is not bound in this destructuring form"})
     (lint! "(defn f [{:foo/keys [a & :quux] :or {:quux 1}}] a)"
            '{:linters {:unused-binding {:level :warning}}})))
  (testing "unused :keys! binding"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 16, :level :warning, :message "unused binding x"})
     (lint! "(let [{:keys! [x]} {}])"
            '{:linters {:unused-binding {:level :warning}}})))
  (testing "Clojure 1.13: binding symbols can only appear before &, keys after"
    (doseq [directive [":keys" ":syms" ":strs" ":keys!" ":syms!" ":strs!"]]
      (assert-submaps2
       '({:file "<stdin>", :level :error,
          :message "Binding symbols can only appear before &, use keys after: z"})
       (lint! (str "(defn foo [{" directive " [x & z]}] x)")
              '{:linters {:unresolved-symbol {:level :error}}})))
    (testing "each binding symbol after & is reported"
      (assert-submaps2
       '({:file "<stdin>", :level :error,
          :message "Binding symbols can only appear before &, use keys after: x"}
         {:file "<stdin>", :level :error,
          :message "Binding symbols can only appear before &, use keys after: y"}
         {:file "<stdin>", :level :error,
          :message "Binding symbols can only appear before &, use keys after: z"})
       (lint! "(let [{:keys [& x y z]} {}])"
              '{:linters {:unresolved-symbol {:level :error}}})))
    (testing "qualified symbol after & is also rejected"
      (assert-submaps2
       '({:file "<stdin>", :level :error,
          :message "Binding symbols can only appear before &, use keys after: y/z"})
       (lint! "(defn foo [{:keys! [x & y/z :w]}] x)"
              '{:linters {:unresolved-symbol {:level :error}}}))))
  (testing "Clojure 1.13: literal keys after & are allowed"
    (is (empty? (lint! "(let [{:keys [x & :y]} {}] x)"
                       '{:linters {:unresolved-symbol {:level :error}}})))
    (is (empty? (lint! "(let [{:keys! [x & :y :z]} {}] x)"
                       '{:linters {:unresolved-symbol {:level :error}}})))
    (is (empty? (lint! "(let [{:syms! [x & :y 'z \"w\"]} {}] x)"
                       '{:linters {:unresolved-symbol {:level :error}}})))
    (is (empty? (lint! "(let [{:strs! [x & \"y\"]} {}] x)"
                       '{:linters {:unresolved-symbol {:level :error}}}))))
  (testing "Clojure 1.13: & can only appear once"
    (assert-submaps2
     '({:file "<stdin>", :level :error,
        :message "& can only appear once in map destructuring"})
     (lint! "(let [{:keys [x & :y & :z]} {}] x)"
            '{:linters {:unresolved-symbol {:level :error}}}))))

(deftest nested-required-keys-test
  (let [nested "(defn f [{{:keys! [id]} :payload}] id)\n"]
    (testing "a nested :keys! form requires its keys, issue #3090"
      (assert-submaps2
       '({:row 2 :col 14 :message "Missing required key: :id"})
       (lint! (str nested "(f {:payload {}})") type-config))
      (is (empty? (lint! (str nested "(f {:payload {:id 1}})") type-config))))
    (testing "a nested :keys! form requires its lookup key"
      (assert-submaps2
       '({:row 2 :col 4 :message "Missing required key: :payload"})
       (lint! (str nested "(f {})") type-config)))
    (testing "a nested :keys! form rejects a nil value"
      (assert-submaps2
       '({:row 2 :col 14 :message "Expected: map, received: nil."})
       (lint! (str nested "(f {:payload nil})") type-config))))
  (testing "an :or default for the lookup key requires no keys"
    (is (empty? (lint! "(defn f [{{:keys! [id]} :payload :or {:payload {:id 1}}}] id) (f {})"
                       type-config))))
  (testing "nested :strs!, :syms! and :req! forms require their keys"
    (assert-submaps2
     '({:message "Missing required key: \"id\""}
       {:message "Missing required key: id"}
       {:message "Missing required key: :id"})
     (lint! "(defn s [{{:strs! [id]} :p}] id) (s {:p {}})
(defn y [{{:syms! [id]} :p}] id) (y {:p {}})
(defn r [{{:req! {a :id}} :p}] a) (r {:p {}})" type-config)))
  (testing "a :keys! form two levels deep requires its keys"
    (assert-submaps2
     '({:row 2 :message "Missing required key: :id"})
     (lint! "(defn f [{{{:keys! [id]} :b} :a}] id)\n(f {:a {:b {}}})" type-config)))
  (testing ":missing in a nested form keeps its keys optional"
    (is (empty? (lint! "(defn f [{{:keys! [id] :missing m} :payload}] [id m]) (f {:payload {}})"
                       type-config))))
  (testing ":missing in the outer form keeps nested keys optional"
    (is (empty? (lint! "(defn f [{{:keys! [id]} :payload :missing m}] [id m]) (f {:payload {}})"
                       type-config))))
  (testing "a :keys! form nested in a vector requires no keys"
    (is (empty? (lint! "(defn f [{[{:keys! [id]}] :items}] id) (f {:items [{}]})"
                       type-config)))))

(deftest req!-destructuring-test
  (testing ":req! binds its entries"
    (is (empty? (lint! "(let [{:req! {a :x {:keys [b]} :y} :as m} {:x 1 :y {}}] [a b m])"
                       '{:linters {:unresolved-symbol {:level :error}
                                   :unused-binding {:level :warning}}}))))
  (testing "unused :req! binding"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 15, :level :warning, :message "unused binding a"})
     (lint! "(let [{:req! {a :x}} {:x 1}])"
            '{:linters {:unused-binding {:level :warning}}})))
  (testing ":req! rejects a default"
    (assert-submaps2
     '({:file "<stdin>", :level :error,
        :message "Can't supply default value for required binding: a"})
     (lint! "(let [{:req! {a :x} :or {a 1}} {:x 1}] a)")))
  (testing ":req! reports a duplicate key and a missing value"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 20, :level :error, :message "duplicate key a"})
     (lint! "(let [{:req! {a :x a :y}} {:x 1 :y 2}] a)"
            '{:linters {:unused-binding {:level :off}}}))
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 15, :level :error, :message "missing value for key a"})
     (lint! "(let [{:req! {a}} {}])")))
  (testing ":req! rejects a directive key"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 15, :level :error,
        :message "Directives are not allowed in :req!: :keys"})
     (lint! "(let [{:req! {:keys [a]}} {:a 1}])")))
  (testing ":req! rejects a value other than a map"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 14, :level :error, :message ":req! value must be a map"})
     (lint! "(let [{:req! [a :x]} {:x 1}])")))
  (testing ":req! keys are required for callers"
    (assert-submaps2 '({:row 1 :level :error :message "Missing required key: :x"})
                     (lint! "(defn f [{:req! {a :x}}] a) (f {})" type-config))
    (assert-submaps2 '({:row 1 :level :error :message "Missing required key: :y"})
                     (lint! "(defn f [{:req! {{:keys [b]} :y}}] b) (f {})" type-config))
    (is (empty? (lint! "(defn f [{:req! {{:keys [b]} :y}}] b) (f {:y {}})" type-config)))
    (is (empty? (lint! "(defn f [{:req! {a :x} :missing m}] [a m]) (f {})" type-config)))))

(deftest invalid-amp-binding-test
  (testing "CLJ-2954: & is not a valid local binding name"
    (doseq [snippet ["(let [& 42] nil)"
                     "(loop [& 1] (recur 1))"
                     "(let [a 1 & 2] a)"
                     "(for [x [1] :let [& 2]] x)"
                     "(let [{& :x} {}] nil)"
                     "(let [{:as &} {}] nil)"
                     "(let [[a & &] [1 2 3]] a)"
                     "(let [[a :as &] [1]] a)"
                     "(as-> 1 &)"
                     "(with-open [& nil])"
                     "(defn foo [{& :x}] nil)"]]
      (assert-submaps2
       '({:file "<stdin>", :level :error, :message "Invalid binding: &"})
       (lint! snippet))))
  (testing "& allowed as rest marker and catch binding"
    (is (empty? (lint! "(let [[a & b] [1 2]] [a b])")))
    (is (empty? (lint! "(fn [a & b] [a b])")))
    (is (empty? (lint! "(let [[a & bs :as all] [1]] [a bs all])")))
    (is (empty? (lint! "(let [{:keys [x & :z]} {}] x)")))
    (is (empty? (lint! "(try nil (catch Exception & nil))")))))

(deftest defaults-destructuring-test
  (testing "Clojure 1.13 alpha4: :or accepts literal keys"
    (is (empty?
         (lint! "(let [{:keys [& :rebilling :repeat]
                        referralamount :amount
                        :or {referralamount 0
                             :rebilling false
                             :repeat false}}
                       {:amount 13}]
                   [referralamount])"
                '{:linters {:unresolved-symbol {:level :error}}}))))
  (testing "literal key defaults can refer to bound keys"
    (is (empty? (lint! "(let [{:keys [x] :or {:x 1}} {}] x)"
                       '{:linters {:unresolved-symbol {:level :error}}}))))
  (testing "literal keys after & do not bind locals"
    (is (empty? (lint! "(let [{:keys [& :rebilling] :or {:rebilling false}} {}] 1)"
                       '{:linters {:unresolved-symbol {:level :error}}})))
    (assert-submaps2
     '({:file "<stdin>", :level :error,
        :message "Unresolved symbol: rebilling"})
     (lint! "(let [{:keys [& :rebilling]
                    :or {:rebilling false}}
                   {}]
               rebilling)"
            '{:linters {:unresolved-symbol {:level :error}}})))
  (testing "every key spelling defaults its binding"
    (doseq [snippet ["(let [{:strs [c] :or {\"c\" 1}} {}] 1)"
                     "(let [{:strs [c] :or {c 1}} {}] 1)"
                     "(let [{:syms [c] :or {'c 1}} {}] 1)"
                     "(let [{:syms [c] :or {c 1}} {}] 1)"]]
      (assert-submaps2
       '({:file "<stdin>", :level :warning, :message "unused binding c"}
         {:file "<stdin>", :level :warning, :message "unused default for binding c"})
       (lint! snippet '{:linters {:unused-binding {:level :warning}}})))
    (doseq [snippet ["(let [{:foo/keys [x] :or {:foo/x 1}} {}] 1)"
                     "(let [{:foo/keys [x] :or {x 1}} {}] 1)"]]
      (assert-submaps2
       '({:file "<stdin>", :level :warning, :message "unused binding x"}
         {:file "<stdin>", :level :warning, :message "unused default for binding x"})
       (lint! snippet '{:linters {:unused-binding {:level :warning}}})))
    (assert-submaps2
     '({:file "<stdin>", :level :warning, :message "unused binding y"}
       {:file "<stdin>", :level :warning, :message "unused default for binding y"})
     (lint! "(let [{y :x :or {:x 1}} {}] 1)"
            '{:linters {:unused-binding {:level :warning}}})))
  (testing ":or key matching no destructured key"
    (doseq [[snippet k] [["(let [{:keys [x] :or {:y 1}} {}] x)" ":y"]
                         ["(let [{:keys [c] :or {\"c\" 10}} {}] c)" "\"c\""]
                         ["(let [{:syms [x] :or {:x 1}} {}] x)" ":x"]
                         ["(let [{:strs [x] :or {:x 1}} {}] x)" ":x"]
                         ["(let [{:foo/keys [x] :or {:x 1}} {}] x)" ":x"]
                         ["(let [{:keys [x] :or {foo/x 1}} {}] x)" "foo/x"]]]
      (assert-submaps2
       [{:file "<stdin>", :level :warning,
         :message (str k " is not bound in this destructuring form")}]
       (lint! snippet '{:linters {:unused-binding {:level :warning}}}))))
  (testing ":defaults binds nothing"
    (assert-submaps2
     '({:file "<stdin>", :level :error, :message "Unresolved symbol: ds"})
     (lint! "(let [{:keys [a] :or {a 1} :defaults ds} {}] [a ds])"
            '{:linters {:unresolved-symbol {:level :error}}}))))

(deftest required-binding-default-test
  (testing ":or default for required binding is a compile error in Clojure 1.13"
    (doseq [snippet ["(let [{:keys! [x] :or {x 1}} {}] x)"
                     "(let [{:keys! [x] :or {:x 1}} {}] x)"
                     "(let [{:syms! [x] :or {x 1}} {}] x)"
                     "(let [{:strs! [x] :or {x 1}} {}] x)"
                     "(let [{:keys! [:x] :or {x 1}} {}] x)"
                     "(let [{:or {x 1} :keys! [x]} {}] x)"]]
      (assert-submaps2
       '({:file "<stdin>", :level :error, :message "Can't supply default value for required binding: x"})
       (lint! snippet))))
  (testing ":or default allowed for non-required bindings"
    (is (empty? (lint! "(let [{:keys [x] :or {x 1}} {}] x)")))
    (is (empty? (lint! "(let [{x :x :keys! [y] :or {x 1}} {:y 1}] [x y])"))))
  (testing "a second binding for the key does not hide the required one"
    (assert-submaps2
     '({:file "<stdin>", :level :error,
        :message "Can't supply default value for required binding: a"})
     (lint! "(let [{:keys! [a] x :a :or {:a 1}} {}] [a x])")))
  (testing "a required key after & takes no default either"
    (assert-submaps2
     '({:file "<stdin>", :level :error,
        :message "Can't supply default value for required key: :x"})
     (lint! "(let [{:keys! [& :x] :or {:x 1}} {}] :ok)"))
    (is (empty? (lint! "(let [{:keys [& :x] :or {:x 1}} {}] :ok)")))
    (testing "a later optional occurrence does not undo the required one"
      (assert-submaps2
       '({:file "<stdin>", :level :error,
          :message "Can't supply default value for required key: :x"})
       (lint! "(let [{:keys! [& :x] :keys [& :x] :or {:x 1}} {}] :ok)")))))

(deftest or-key-shapes-test
  (testing "nil and false are map keys like any other"
    (is (empty? (lint! "(let [{x nil :or {nil 2}} {}] x)")))
    (is (empty? (lint! "(let [{x false :or {false 2}} {}] x)"))))
  (testing "after & the entry is the key itself, no :keys/:strs/:syms reading"
    (is (empty? (lint! "(let [{:keys [& \"foo\"] :or {\"foo\" 1} :all d} {}] d)")))
    (is (empty? (lint! "(let [{:strs [& :foo] :or {:foo 1} :all d} {}] d)"))))
  (testing "a nested binding form reads its key"
    (is (empty? (lint! "(let [{[x] :foo :or {:foo [1]}} {}] x)")))
    (is (empty? (lint! "(let [{{:keys [y]} :foo :or {:foo {}}} {}] y)"
                       '{:linters {:unused-binding {:level :off}}}))))
  (testing "bindings whose key we can't read are told apart by name"
    (is (empty? (lint! "(let [{a [:a] b [:b] :or {a 1 b 2}} {}] [a b])"))))
  (testing ":all and :select read the defaults of nested map forms"
    (let [cfg '{:linters {:unused-binding {:level :warning}}}
          unused-x '({:file "<stdin>", :level :warning, :message "unused binding x"})
          unused-x+default (concat unused-x '({:file "<stdin>", :level :warning,
                                               :message "unused default for binding x"}))]
      (assert-submaps2
       unused-x
       (lint! "(let [{{:keys [x] :or {x 1}} :sub :all m} {:sub {}}] m)" cfg))
      (assert-submaps2
       unused-x
       (lint! "(let [{{:keys [x] :or {x 1}} :sub :select s} {:sub {}}] s)" cfg))
      (testing ":excess reads no defaults"
        (assert-submaps2
         unused-x+default
         (lint! "(let [{{:keys [x] :or {x 1}} :sub :excess e} {:sub {}}] e)" cfg)))
      (testing ":all reads no defaults of a map form inside a vector"
        (assert-submaps2
         unused-x+default
         (lint! "(let [{[{:keys [x] :or {x 1}}] :sub :all m} {:sub [{}]}] m)" cfg)))
      (testing "and neither does a form without those directives"
        (assert-submaps2
         unused-x+default
         (lint! "(let [{{:keys [x] :or {x 1}} :sub} {:sub {}}] :none)" cfg)))))
  (testing "a key we can't read is left alone"
    (is (empty? (lint! "(let [{c [:x] :or {[:x] 2}} {}] c)"
                       '{:linters {:unused-binding {:level :warning}}}))))
  (testing "one default for a key read by more than one binding"
    (assert-submaps2
     '({:file "<stdin>", :level :warning, :message "unused binding y"})
     (lint! "(let [{x :a y :a :or {:a 1}} {}] x)"
            '{:linters {:unused-binding {:level :warning}}}))
    (testing "reported once when no binding uses it"
      (assert-submaps2
       '({:file "<stdin>", :level :warning, :message "unused binding x"}
         {:file "<stdin>", :level :warning, :message "unused binding y"}
         {:file "<stdin>", :level :warning, :message "unused default for binding x"})
       (lint! "(let [{x :a y :a :or {:a 1}} {}] 1)"
              '{:linters {:unused-binding {:level :warning}}})))))

(deftest multiple-or-defaults-test
  (testing "one key defaulted under both spellings is a compile error in Clojure 1.13"
    (doseq [[snippet k] [["(let [{:keys [x] :or {x 1 :x 2}} {}] x)" ":x"]
                         ["(let [{:keys [x] :or {:x 2 x 1}} {}] x)" "x"]
                         ["(let [{:keys [x] :or {:x 1 :x 2}} {}] x)" ":x"]
                         ["(let [{:strs [c] :or {c 1 \"c\" 2}} {}] c)" "\"c\""]
                         ["(let [{:syms [c] :or {c 1 'c 2}} {}] c)" "'c"]]]
      (assert-submaps2
       [{:file "<stdin>", :level :error,
         :message (str "Multiple :or defaults for same key: " k)}]
       (lint! snippet))))
  (testing "defaults for different keys"
    (is (empty? (lint! "(let [{:keys [x y] :or {x 1 :y 2}} {}] [x y])")))))
