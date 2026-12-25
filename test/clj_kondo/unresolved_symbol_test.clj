(ns clj-kondo.unresolved-symbol-test
  (:require
   [clj-kondo.test-utils :refer [assert-submaps2 lint!] :rename {assert-submaps2 assert-submaps}]
   [clojure.edn :as edn]
   [clojure.java.io :as io]
   [clojure.string :as str]
   [clojure.test :refer [deftest is testing]]))

(deftest unresolved-symbol-test
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 2,
      :level :error,
      :message "Unresolved symbol: x"})
   (lint! "(x)" "--config" "{:linters {:unresolved-symbol {:level :error}}}"))
  (testing "unresolved symbol is reported only once"
    (assert-submaps
     '({:file "<stdin>",
        :row 1,
        :col 2,
        :level :error,
        :message "Unresolved symbol: x"})
     (lint! "(x)(x)" "--config" "{:linters {:unresolved-symbol {:level :error}}}")))
  (testing "unresolved symbol is reported multiple times if configured"
    (assert-submaps
     '({:file "<stdin>",
        :row 1,
        :col 2,
        :level :error,
        :message "Unresolved symbol: x"}
       {:file "<stdin>",
        :row 1,
        :col 5,
        :level :error,
        :message "Unresolved symbol: x"})
     (lint! "(x)(x)" "--config" "{:linters {:unresolved-symbol {:level :error}}}"
            {:linters {:unresolved-symbol {:report-duplicates true}}})))
  (assert-submaps
   '({:file "corpus/unresolved_symbol.clj",
      :row 11,
      :col 4,
      :level :error,
      :message "Unresolved symbol: unresolved-fn1"}
     {:file "corpus/unresolved_symbol.clj",
      :row 15,
      :col 1,
      :level :error,
      :message "clojure.set/join is called with 0 args but expects 2 or 3"}
     {:file "corpus/unresolved_symbol.clj",
      :row 18,
      :col 2,
      :level :error,
      :message "Unresolved symbol: foo"}
     {:file "corpus/unresolved_symbol.clj",
      :row 22,
      :col 1,
      :level :error,
      :message "unresolved-symbol2/bar is called with 1 arg but expects 0"})
   (lint! (io/file "corpus" "unresolved_symbol.clj")
          '{:linters {:unresolved-symbol {:level :error}}}))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 1,
      :level :error,
      :message "Unresolved symbol: x"})
   (lint! "x"
          '{:linters {:unresolved-symbol {:level :error}}}))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 20,
      :level :warning,
      :message "namespace clojure.pprint is required but never used"}
     {:file "<stdin>",
      :row 1,
      :col 49,
      :level :error,
      :message "Unresolved symbol: pprint"})
   (lint! "(ns foo (:require [clojure.pprint :as pprint])) pprint"
          '{:linters {:unresolved-symbol {:level :error}}}))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 20,
      :level :warning,
      :message "namespace clojure.pprint is required but never used"}
     {:file "<stdin>",
      :row 1,
      :col 50,
      :level :error,
      :message "Unresolved symbol: pprint"})
   (lint! "(ns foo (:require [clojure.pprint :as pprint])) (pprint)"
          '{:linters {:unresolved-symbol {:level :error}}}))
  (testing "slurp is unresolved in the cljs part of cljc"
    (assert-submaps
     '({:file "<stdin>",
        :row 1,
        :col 1,
        :level :error,
        :message "Unresolved symbol: slurp"})
     (lint! "slurp"
            '{:linters {:unresolved-symbol {:level :error}}}
            "--lang" "cljc")))
  (testing "metadata in ns macro is linted"
    (assert-submaps
     '({:file "<stdin>", :row 1, :col 25, :level :error, :message "Unresolved symbol: a"}
       {:file "<stdin>", :row 1, :col 30, :level :error, :message "clojure.core/inc is called with 0 args but expects 1"})
     (lint! "(ns foo \"docstring\" {:a a :b (inc)})"
            '{:linters {:unresolved-symbol {:level :error}}})))
  (testing "position"
    (assert-submaps
     '({:file "<stdin>", :row 2, :col 2, :level :error, :message "Unresolved symbol: split-arguments-string"})
     (lint!
      "(ns babashka.process-test (:require [clojure.test :as t :refer [deftest is]]))
(split-arguments-string)
(split-arguments-string)"
      '{:linters
        {:unused-namespace {:level :off}
         :unresolved-symbol {:level :error}}})))
  (testing "config is merged"
    (is (empty? (lint! "(ns foo (:require [clojure.test :as t])) (t/is (foo? (inc 1))) (t/is (bar? (inc 1)))"
                       '{:linters {:unresolved-symbol {:level :error
                                                       :exclude [(clojure.test/is [foo?])
                                                                 (clojure.test/is [bar?])]}}}))))
  (testing "unknown java class"
    (assert-submaps
     '({:file "<stdin>", :row 1, :col 11, :level :error, :message "Unresolved symbol: Foo"})
     (lint! "(ns foo) (Foo 1)"
            '{:linters {:unresolved-symbol {:level :error}}}))
    (assert-submaps
     '({:file "<stdin>", :row 1, :col 11, :level :error, :message "Unresolved symbol: Foo"})
     (lint! "(ns foo) (Foo. 1)"
            '{:linters {:unresolved-symbol {:level :error}}})))
  ;; Preventing false positives
  (is (empty? (lint! "slurp"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(try 1 (catch Exception e e) (finally 3))"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(defmulti foo (fn [_])) (defmethod foo :dude [_]) (foo 1)"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(defonce foo (fn [_])) (foo 1)"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(defmacro foo [] `(let [x# 1]))"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(definline foo [] `(let [x# 1]) (foo))"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(let [e (Exception.)] (.. e getCause getMessage))"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "`(let [e# (Exception.)] (.. e# getCause getMessage))"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "`~@(let [v nil] (resolve v))"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "#inst \"2019\""
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(if-some [foo true] foo false)"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(ns foo) (defn foo [_ _ _]) (foo x y z)"
                     '{:linters {:unresolved-symbol {:level :error
                                                     :exclude [(foo/foo [x y z])]}}})))
  (is (empty? (lint! "(defprotocol IFoo) IFoo"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(defrecord Foo []) Foo"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(deftype Foo []) Foo"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "Object BigDecimal"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(ns foo (:import [my.package Foo])) Foo"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(ns foo (:import (my.package Foo))) Foo"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(ns foo (:import my.package.Foo)) Foo"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(dotimes [_ 10] (println \"hello\"))"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(let [{{:keys [:a]} :stats} {:stats {:a 1}}] a)"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "java.math.BitSieve"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "Class Object Cloneable NoSuchFieldError String"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(let [{:keys [:as]} {:as 1}] as)"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(as-> 1 x)"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(let [x 1 {:keys [:a] :or {a x}} {:a 1}])"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(defmacro foo [] &env &form)"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(ns foo) (declare deathmacro) (deathmacro foo [] &env &form)"
                     '{:lint-as {foo/deathmacro clojure.core/defmacro}
                       :linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(let [a (into-array [])] (areduce a i ret 0 (+ ret (aget a i))))"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(this-as x [x x x])"
                     '{:linters {:unresolved-symbol {:level :error}}}
                     "--lang" "cljs")))
  (is (empty? (lint! "(as-> 10 x (inc x) (inc x))"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "((memfn ^String substring start end) \"foo\" 0 1)"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(goog-define foo \"default\")"
                     '{:linters {:unresolved-symbol {:level :error}}}
                     "--lang" "cljs")))
  (is (empty? (lint! "(definterface Foo (foo [])) Foo"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "Var Namespace LazySeq UUID"
                     '{:linters {:unresolved-symbol {:level :error}}}
                     "--lang" "cljs")))
  (is (empty? (lint! "(defn str-to-str [s] {:post [(string? %)]} s)"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(fn [s] {:post [(string? %)]} s)"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (:findings
               (edn/read-string
                (with-out-str
                  (lint! "#(inc %4)"
                         '{:linters {:unused-binding {:level :error}}
                           :output {:format :edn}}))))))
  (is (empty? (lint! "(ns foo (:import [java.util.regex Pattern])) Pattern/compile"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  ;; although this isn't correct at run-time, preventing a namespace or class
  ;; symbol from being reported as unresolved is generally better
  (is (empty? (lint! "(ns foo (:require [clojure.core])) clojure.core"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(ns foo (:require [clojure.string :refer :all]))
                      join starts-with? ends-with?"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(when-first [a [1 2 3]] a)"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(ns foo (:import [goog.date UtcDateTime]))
                      (defn utc [x] (UtcDateTime.fromTimestamp x))"
                     '{:linters {:unresolved-symbol {:level :error}}}
                     "--lang" "cljs")))
  (is (empty? (lint! "(import '[java.foo Bar Baz]) Bar Baz"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "
(defmulti example first)

(defmethod example :x
  f
  ([] :foo)
  ([[_ v]]
   [(f) :bar]))"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "
(ns app.core
  (:require [slingshot.slingshot]))

(slingshot.slingshot/try+
 x
 (:foo x))

" '{:linters {:unresolved-symbol {:exclude [(slingshot.slingshot/try+)]}}})))
  (is (empty? (lint! "(def ^name.fraser.neil.plaintext.diff_match_patch dmp 1)"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (testing "known java classes"
    (is (empty? (lint! "(String. \"a\")"
                       '{:linters {:unresolved-symbol {:level :error}}})))))

(deftest def-self-reference-test
  (is (empty? (lint! "(ns demo (:require [clojure.test :refer :all]))
                      (def client (identity client))
                      (deftest client-test (is (some? client)))"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(ns demo (:require [clojure.test :refer [deftest is]]))
                      (def client (identity client))
                      (deftest client-test (is (some? client)))"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(ns demo)
                      (def client (identity client))"
                     '{:linters {:unresolved-symbol {:level :error}}}))))

(deftest cljs-property-access-test
  (is (empty? (lint! "(defn editable? [coll] (satisfies? cljs.core.IEditableCollection coll))"
                     '{:linters {:unresolved-symbol {:level :error}}}))))

(deftest unresolved-dot-symbol-test
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 11, :level :error, :message "Unresolved symbol: ."})
   (lint! "(or false . true)"
          '{:linters {:unresolved-symbol {:level :error}}})))

(deftest unresolved-class-in-cljs-test
  (assert-submaps
   [{:file "<stdin>",
     :row 1,
     :col 1,
     :level :error,
     :message "Unresolved symbol: String"}
    {:file "<stdin>",
     :row 1,
     :col 8,
     :level :error,
     :message "Unresolved symbol: Exception"}]
   (lint! "String Exception"
          '{:linters {:unresolved-symbol {:level :error}}}
          "--lang" "cljs"))
  (is (empty?
       (lint! "(deftype Foo [] Object (toString [_] \"hello\"))"
              '{:linters {:unresolved-symbol {:level :error}}}
              "--lang" "cljs")))
  (testing "type hints are ignored in CLJS, so writing .cljc files is less cumbersome"
    (is (empty?
         (lint! "(defn foo ^String [x] x)"
                '{:linters {:unresolved-symbol {:level :error}}}
                "--lang" "cljc")))))

(deftest forward-reference-comment-test
  (assert-submaps
   [{:row 1,
     :col 20,
     :level :error,
     :message "Unresolved symbol: baz"}]
   (lint! "(ns foo) (comment (baz))"
          {:linters {:unresolved-symbol {:level :error}}}))

  (assert-submaps
   [{:row 1,
     :col 19,
     :level :error,
     :message "Unresolved symbol: baz"}]
   (lint! "(ns foo) (comment baz)"
          {:linters {:unresolved-symbol {:level :error}}}))

  (assert-submaps
   [{:row 1,
     :col 24,
     :level :error,
     :message "Unresolved symbol: square"}]
   (lint! "(ns foo) (comment (map square [1 2 3]))"
          {:linters {:unresolved-symbol {:level :error}}}))

  (is (empty? (lint! "(ns foo) (comment (bar)) (defn bar [])"
                     {:linters {:unresolved-symbol {:level :error}}})))

  (is (empty? (lint! "(ns foo) (comment (identity (bar))) (defn bar [])"
                     {:linters {:unresolved-symbol {:level :error}}})))

  (is (empty? (lint! "(ns foo) (comment bar) (def bar :baz)"
                     {:linters {:unresolved-symbol {:level :error}}})))

  (is (empty? (lint! "(ns foo) (comment bar) (def bar :baz)"
                     {:linters {:unresolved-symbol {:level :error}}})))

  (is (empty? (lint! "(ns foo) (comment (map square [1 2 3])) (defn square [x] (* x x))"
                     {:linters {:unresolved-symbol {:level :error}}}))))

(deftest type-hints-test
  (is (empty? (lint! "(ns my-app
  (:refer-clojure :exclude [double int]))

(defn scalb
  [x exp]
  (Math/scalb ^double x ^int exp))"
                     {:linters {:unresolved-symbol {:level :error}
                                :unused-excluded-var {:level :off}}})))
  (is (empty? (lint! "
(^[_] java.net.URI/new \"http://localhost\")
(^[long/1] java.net.URI/new \"http://localhost\")
(^[short/2] java.net.URI/new \"http://localhost\")
(^[String/3] java.net.URI/new \"http://localhost\")"
                     {:linters {:unresolved-symbol {:level :error}}}))))

(deftest clojure-1-12-test
  (assert-submaps '({:file "<stdin>", :row 1, :col 8, :level :error, :message "Unresolved symbol: bytex/1"})
                  (lint!
                   "byte/1 bytex/1"
                   {:linters {:unresolved-symbol {:level :error}}})))

(deftest clojure-1-13-default-imports-test
  (doseq [class '[AutoCloseable BootstrapMethodError ClassValue ExceptionInfo
                  IllegalCallerException LayerInstantiationException ModuleLayer
                  ProcessHandle ReflectiveOperationException StackWalker]]
    (testing (str class " resolves in Clojure without an import")
      (is (empty? (lint! (format "(ns foo) (instance? %s 1)" class)
                         {:linters {:unresolved-symbol {:level :error}}})))))
  (testing "StackWalker is unresolved in ClojureScript"
    (assert-submaps
     '({:row 1 :col 21 :level :error :message "Unresolved symbol: StackWalker"})
     (lint! "(ns foo) (instance? StackWalker 1)"
            {:linters {:unresolved-symbol {:level :error}}}
            "--lang" "cljs")))
  (testing "an explicit import of ExceptionInfo is used"
    (is (empty? (lint! "(ns foo (:import [clojure.lang ExceptionInfo])) (try 1 (catch ExceptionInfo e e))"
                       {:linters {:unresolved-symbol {:level :error}
                                  :unused-import {:level :warning}}})))))

(deftest exclude-patterns-test
  (assert-submaps
   '({:file "<stdin>", :row 3, :col 38, :level :error, :message "Unresolved symbol: x"})
   (lint! (str/join "\n"
                    (map pr-str '[(ns scratch)

                                  (defmacro match
                                    {:clj-kondo/config
                                     '{:linters {:unresolved-symbol {:exclude-patterns ["^\\?"]}}}}
                                    [& _xs])

                                  (match {:foo ?foo} {:foo :bar}
                                         [?foo x])]))
          {:linters {:unresolved-symbol {:exclude-patterns ["^\\?"]
                                         :level :error}}})))

(deftest extend-type-cljs-test
  (is (empty?
       (lint! "(extend-type bigint IDeref (-deref [_]))"
              {:linters {:unresolved-symbol {:level :error}}}
              "--lang" "cljs"))))
