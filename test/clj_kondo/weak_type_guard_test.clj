(ns clj-kondo.weak-type-guard-test
  (:require
   [clj-kondo.test-utils :refer [lint! assert-submaps2]]
   [clojure.test :as t :refer [deftest is testing]]))

(def config
  {:linters {:type-mismatch {:level :error}}})

(deftest meta-guard-test
  (testing "instance? IMeta warns on with-meta"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 63, :level :warning,
        :message "Guard checks IMeta, but with-meta expects IObj."})
     (lint! "(defn f [x m] (if (instance? clojure.lang.IMeta x) (with-meta x m) x))" config)))
  (testing "instance? of an imported IMeta warns on vary-meta"
    (assert-submaps2
     '({:file "<stdin>", :row 2, :col 50, :level :warning,
        :message "Guard checks IMeta, but vary-meta expects IObj."})
     (lint! "(ns foo (:import [clojure.lang IMeta]))
(defn f [x m] (if (instance? IMeta x) (vary-meta x assoc :a m) x))" config)))
  (testing "instance? IMeta warns on alter-meta! and reset-meta!"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 67, :level :warning,
        :message "Guard checks IMeta, but alter-meta! expects IReference."}
       {:file "<stdin>", :row 1, :col 94, :level :warning,
        :message "Guard checks IMeta, but reset-meta! expects IReference."})
     (lint! "(defn f [x m] (when (instance? clojure.lang.IMeta x) (alter-meta! x assoc :a m) (reset-meta! x m)))" config)))
  (testing "instance? IObj allows with-meta"
    (is (empty? (lint! "(defn f [x m] (if (instance? clojure.lang.IObj x) (with-meta x m) x))" config))))
  (testing "instance? IReference allows alter-meta!"
    (is (empty? (lint! "(defn f [x m] (when (instance? clojure.lang.IReference x) (alter-meta! x assoc :a m)))" config))))
  (testing "vector? allows with-meta"
    (is (empty? (lint! "(defn f [x m] (if (vector? x) (with-meta x m) x))" config))))
  (testing "a local named IMeta is not a class"
    (is (empty? (lint! "(defn f [x m IMeta] (if (instance? IMeta x) (with-meta x m) x))" config)))))

(deftest deref-guard-test
  (testing "instance? IDeref warns on reset! and swap!"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 61, :level :warning,
        :message "Guard checks deref, but reset! expects atom."}
       {:file "<stdin>", :row 1, :col 73, :level :warning,
        :message "Guard checks deref, but swap! expects atom."})
     (lint! "(defn f [x] (when (instance? clojure.lang.IDeref x) (reset! x 1) (swap! x inc)))" config)))
  (testing "instance? IAtom allows reset!"
    (is (empty? (lint! "(defn f [x] (when (instance? clojure.lang.IAtom x) (reset! x 1)))" config)))))

(deftest collection-guard-test
  (testing "coll? warns on assoc"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 34, :level :warning,
        :message "Guard checks collection, but assoc expects associative collection or nil."})
     (lint! "(defn f [x] (if (coll? x) (assoc x :a 1) x))" config)))
  (testing "associative? warns on dissoc"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 42, :level :warning,
        :message "Guard checks associative collection, but dissoc expects map or nil."})
     (lint! "(defn f [x] (if (associative? x) (dissoc x :a) x))" config)))
  (testing "sequential? warns on peek and coll? warns on pop in cond"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 41, :level :warning,
        :message "Guard checks sequential collection, but peek expects stack (list, vector, etc.)."}
       {:file "<stdin>", :row 1, :col 59, :level :warning,
        :message "Guard checks collection, but pop expects stack (list, vector, etc.)."})
     (lint! "(defn f [x] (cond (sequential? x) (peek x) (coll? x) (pop x)))" config)))
  (testing "coll? warns on assoc in the else branch of if-not"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 40, :level :warning})
     (lint! "(defn f [x] (if-not (coll? x) x (assoc x :a 1)))" config)))
  (testing "coll? warns on assoc in a later and arg"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 35, :level :warning})
     (lint! "(defn f [x] (and (coll? x) (assoc x :a 1)))" config)))
  (testing "map? and coll? in either order allow assoc"
    (is (empty? (lint! "(defn f [x] (if (and (coll? x) (map? x)) (assoc x :a 1) x))
(defn g [x] (if (and (map? x) (coll? x)) (assoc x :a 1) x))" config))))
  (testing "a nested map? allows assoc"
    (is (empty? (lint! "(defn f [x] (when (coll? x) (when (map? x) (assoc x :a 1))))" config))))
  (testing "coll? allows count and conj"
    (is (empty? (lint! "(defn f [x] (if (coll? x) [(count x) (conj x 1)] x))" config))))
  (testing "nil? allows assoc"
    (is (empty? (lint! "(defn f [x] (if (nil? x) (assoc x :a 1) x))" config))))
  (testing "number? allows bit-and"
    (is (empty? (lint! "(defn f [x] (if (number? x) (bit-and x 1) x))" config))))
  (testing "a rebound local drops its guard"
    (is (empty? (lint! "(defn f [x] (if (coll? x) (let [x (vec x)] (assoc x 0 1)) x))" config))))
  (testing "a local bound to a map literal allows assoc"
    (is (empty? (lint! "(let [x {:a 1}] (if (coll? x) (assoc x :b 2) x))" config)))))

(deftest cljs-test
  (testing "satisfies? IMeta warns on with-meta"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 51, :level :warning,
        :message "Guard checks IMeta, but with-meta expects IObj."})
     (lint! "(defn f [x m] (if (satisfies? IMeta x) (with-meta x m) x))" config "--lang" "cljs")))
  (testing "implements? cljs.core/IMeta warns on vary-meta"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 62, :level :warning,
        :message "Guard checks IMeta, but vary-meta expects IObj."})
     (lint! "(defn f [x m] (if (implements? cljs.core/IMeta x) (vary-meta x assoc :a m) x))" config "--lang" "cljs")))
  (testing "satisfies? IDeref warns on reset!"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 47, :level :warning,
        :message "Guard checks deref, but reset! expects atom."})
     (lint! "(defn f [x] (if (satisfies? IDeref x) (reset! x 1) x))" config "--lang" "cljs")))
  (testing "satisfies? IWithMeta allows with-meta"
    (is (empty? (lint! "(defn f [x m] (if (satisfies? IWithMeta x) (with-meta x m) x))" config "--lang" "cljs"))))
  (testing "satisfies? IMeta allows alter-meta!"
    (is (empty? (lint! "(defn f [x m] (when (satisfies? IMeta x) (alter-meta! x assoc :a m)))" config "--lang" "cljs"))))
  (testing "a protocol named IMeta in the namespace is not cljs.core/IMeta"
    (is (empty? (lint! "(ns foo (:refer-clojure :exclude [IMeta])) (defprotocol IMeta (foo [_])) (defn f [x m] (if (satisfies? IMeta x) (with-meta x m) x))" config "--lang" "cljs"))))
  (testing "a reader conditional guard warns once in cljc"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 99, :level :warning,
        :message "Guard checks IMeta, but with-meta expects IObj."})
     (lint! "(defn f [x m] (if #?(:clj (instance? clojure.lang.IMeta x) :cljs (satisfies? IMeta x)) (with-meta x m) x))" config "--lang" "cljc"))))

(deftest config-test
  (testing ":weak-type-guard :off silences the warning"
    (is (empty? (lint! "(defn f [x] (if (coll? x) (assoc x :a 1) x))"
                       (assoc-in config [:linters :weak-type-guard :level] :off)))))
  (testing ":type-mismatch :off disables the linter"
    (is (empty? (lint! "(defn f [x] (if (coll? x) (assoc x :a 1) x))"
                       {:linters {:type-mismatch {:level :off}}})))))
