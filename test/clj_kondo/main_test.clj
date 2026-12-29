(ns clj-kondo.main-test
  (:require
   [babashka.fs :as fs]
   [clj-kondo.core :as clj-kondo]
   [clj-kondo.impl.core :as core-impl]
   [clj-kondo.main :refer [main exit-code]]
   [clj-kondo.test-utils :as tu :refer
    [lint! assert-submaps assert-submap submap?
     make-dirs rename-path remove-dir assert-submaps2]]
   [clojure.edn :as edn]
   [clojure.java.io :as io]
   [clojure.string :as str]
   [clojure.test :as t :refer [deftest is testing]]
   [missing.test.assertions]))

(deftest self-lint-test
  (is (empty? (remove #(= "src/scratch.clj" (:file %))
                      (lint! (io/file "src")
                             {:linters {:unresolved-symbol {:level :error}
                                        :unused-binding {:level :warning}}}))))
  (is (empty? (remove #(= "src/scratch.clj" (:file %))
                      (lint! (io/file "test")
                             {:linters {:unresolved-symbol {:level :error}
                                        :unused-binding {:level :warning}}})))))

(deftest inline-def-test
  (let [linted (lint! (io/file "corpus" "inline_def.clj") "--config" "{:linters {:redefined-var {:level :off}}}")
        row-col-files (map #(select-keys % [:row :col :file])
                           linted)]
    (assert-submaps2
     '({:row 5, :col 3, :file "corpus/inline_def.clj"}
       {:row 8, :col 3, :file "corpus/inline_def.clj"}
       {:row 10, :col 10, :file "corpus/inline_def.clj"}
       {:row 12, :col 16, :file "corpus/inline_def.clj"}
       {:row 14, :col 18, :file "corpus/inline_def.clj"}
       {:row 16, :col 8, :file "corpus/inline_def.clj"}
       {:row 20, :col 29, :file "corpus/inline_def.clj"})
     row-col-files)
    (is (= #{"inline def"} (set (map :message linted)))))
  (doseq [lang [:clj :cljs]]
    (is (empty? (lint! "(defmacro foo [] `(def x 1))" "--lang" (name lang))))
    (is (empty? (lint! "(defn foo [] '(def x 3))" "--lang" (name lang)))))
  (is (empty? (lint! "(defn foo [] (comment (def x 1)))")))
  (assert-submaps2
   [{:file "<stdin>", :row 1, :col 48, :level :warning, :message "inline def"}]
   (lint! "(require '[clojure.test :as t]) (t/deftest foo (t/deftest bar))")))

(deftest comment-redef-test
  (testing "usages in comment forms lint against comment form redefinitions"
    (is (empty? (lint! "(ns foo) (defn h [x] x) (comment (defn h [x y] [x y]) (h 1 2))")))
    (is (empty? (lint! "(ns foo) (defn ed [db] db) (comment (def ed (ed 1)) (count (rest (:rows (first ed)))))"
                       '{:linters {:type-mismatch {:level :error}}}))))
  (testing "usages outside comment forms lint against the real def"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 67, :level :error, :message "foo/h is called with 2 args but expects 1"})
     (lint! "(ns foo) (defn h [x] x) (comment (defn h [x y] [x y])) (defn g [] (h 1 2))")))
  (testing "usages in comment forms without redefinition lint against the real def"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 34, :level :error, :message "foo/h is called with 2 args but expects 1"})
     (lint! "(ns foo) (defn h [x] x) (comment (h 1 2))"))))

(deftest def-fn-test
  (let [config {:linters {:def-fn {:level :warning}}
                :lint-as '{some.ns/my-fn clojure.core/fn
                           some.ns/my-reify clojure.core/reify}}
        row-col (fn [results] (map #(select-keys % [:row :col]) results))]
    (let [linted (lint! "(def x (fn [] 1))" config)
          linted-with-lint-as (lint! "(require '[some.ns :refer [my-fn]])\n(def x (my-fn [] 1))" config)]
      (assert-submaps '({:row 1, :col 8}) (row-col linted))
      (assert-submaps '({:row 2, :col 8}) (row-col linted-with-lint-as))
      (is (= #{"Use defn instead of def + fn"}
             (set (map :message linted))
             (set (map :message linted-with-lint-as)))))
    (let [linted (lint! "(def x (let [y 1] (fn [] y)))" config)
          linted-with-lint-as (lint! "(require '[some.ns :refer [my-fn]])\n(def x (let [y 1] (my-fn [] y)))" config)]
      (assert-submaps '({:row 1, :col 19}) (row-col linted))
      (assert-submaps '({:row 2, :col 19}) (row-col linted-with-lint-as))
      (is (= #{"Use defn instead of def + fn"}
             (set (map :message linted))
             (set (map :message linted-with-lint-as)))))
    (doseq [lang [:clj :cljs]]
      (is (empty? (lint! "(def x [(fn [] 1)])" "--lang" (name lang) "--config" (pr-str config))))
      (is (empty? (lint! "(def x (let [x 1] [(fn [] x)]))" "--lang" (name lang) "--config" (pr-str config))))
      (is (empty? (lint! "(def x (reify Object (toString [_] \"x\")))" "--lang" (name lang) "--config" (pr-str config))))
      (is (empty? (lint! "(require '[some.ns :refer [my-reify]]) (def x (my-reify Object (toString [_] \"x\")))" "--lang" (name lang) "--config" (pr-str config))))
      (testing "def + defmethod triggered by def-fn"
        (assert-submaps2
         [{:row 1, :col 8, :level :warning, :message "Use defn instead of def + fn"}]
         (lint! "(def x (defmethod greeting \"English\" [x] x))" "--lang" (name lang) "--config" (pr-str config)))))
    (is (empty? (lint! "(def x (proxy [Object] [] (toString [] \"x\")))" config)))))

(deftest redundant-let-test
  (let [linted (lint! (io/file "corpus" "redundant_let.clj"))
        row-col-files (map #(select-keys % [:row :col :file])
                           linted)]
    (assert-submaps
     '({:row 4, :col 3, :file "corpus/redundant_let.clj"}
       {:row 8, :col 3, :file "corpus/redundant_let.clj"}
       {:row 12, :col 3, :file "corpus/redundant_let.clj"})
     row-col-files)
    (is (= #{"Redundant let expression."} (set (map :message linted)))))
  (assert-submaps '({:file "<stdin>", :row 1, :col 12, :level :warning, :message #"Redundant let"})
                  (lint! "(let [x 2] (let [y 1]))" "--lang" "cljs"))
  (testing "linters still work in areas where arity linter is are disabled"
    (assert-submaps '({:file "<stdin>", :row 1, :col 43, :level :warning, :message #"Redundant let"})
                    (lint! "(reify Object (toString [this] (let [y 1] (let [x y] x))))")))
  (assert-submaps [{:row 1, :col 1 :message #"Redundant let"}] (lint! "(let [] 1)"))
  (is (empty? (lint! "(let [x 2] `(let [y# 3]))")))
  (is (empty? (lint! "(let [x 2] '(let [y 3]))")))
  (is (empty? (lint! "(let [x 2] (let [y 1]) (let [y 2]))")))
  (is (empty? (lint! "(let [x 2] (when true (let [y 1])))")))
  (is (empty? (lint! "(let [z 1] (when true (let [x (let [y 2] y)])))")))
  (is (empty? (lint! "#(let [x 1])")))
  (is (empty? (lint! "(let [x 1] [x (let [y (+ x 1)] y)])")))
  (is (empty? (lint! "(let [x 1] #{(let [y 1] y)})")))
  (is (empty? (lint! "(let [x 1] #:a{:a (let [y 1] y)})")))
  (is (empty? (lint! "(let [x 1] {:a (let [y 1] y)})")))
  (is (empty? (lint! "
(ns foo
  {:clj-kondo/config '{:lint-as {clojure.test.check.generators/let clojure.core/let}}}
  (:require [clojure.test.check.generators :as gen]))

(let [_init-link-events 1]
  (gen/let [_chain-size 2
            _command-chain 2]
    1))
")))
  (is (empty? (lint! "(let [#?@(:clj [x 1])] #?(:clj x))" "--lang" "cljc"))))

(deftest redundant-let-binding
  (let [config {:linters {:redundant-let-binding {:level :warning}}}]
    (assert-submaps [{:row 1, :col 7 :message #"Redundant let binding: x"}]
                    (lint! "(let [x x] x)" config))
    (assert-submaps [{:row 1, :col 18 :message #"Redundant let binding: y"}]
                    (lint! "(for [x xs :let [y y]] x)" config))
    (is (empty? (lint! "(let [x ^foo x] x)" config)))
    (is (empty? (lint! "(let [^foo x x] x)" config)))
    (is (empty? (lint! "(let [x #?(:cljs x :clj y)] x)" config "--lang" "cljc")))
    (assert-submaps [{:row 1, :col 7 :message #"Redundant let binding: x"}]
                    (lint! "(let [x #?(:cljs x :clj x)] x)" config "--lang" "cljc"))))

(deftest redundant-do-test
  (assert-submaps
   '({:row 3, :col 1, :file "corpus/redundant_do.clj" :message "redundant do"}
     {:row 4, :col 7, :file "corpus/redundant_do.clj" :message "redundant do"}
     {:row 5, :col 14, :file "corpus/redundant_do.clj" :message "redundant do"}
     {:row 6, :col 8, :file "corpus/redundant_do.clj" :message "redundant do"}
     {:row 7, :col 16, :file "corpus/redundant_do.clj" :message "redundant do"}
     {:row 8, :col 1, :file "corpus/redundant_do.clj" :message "Missing body in when"}
     {:row 9, :col 12, :file "corpus/redundant_do.clj" :message "redundant do"}
     {:row 10, :col 16, :file "corpus/redundant_do.clj" :message "redundant do"}
     {:row 11, :col 9, :file "corpus/redundant_do.clj" :message "redundant do"}
     {:row 12, :col 17, :file "corpus/redundant_do.clj" :message "redundant do"}
     {:row 13, :col 25, :file "corpus/redundant_do.clj" :message "redundant do"}
     {:row 14, :col 18, :file "corpus/redundant_do.clj" :message "redundant do"})
   (lint! (io/file "corpus" "redundant_do.clj")
          {:linters {:redundant-expression {:level :off}}}))
  (assert-submaps2
   [{:file "<stdin>",
     :row 1,
     :col 27,
     :level :warning,
     :message "redundant do"}]
   (lint! "(try 1 (catch Exception _ (do 1)))"))
  (is (empty? (lint! "(do 1 `(do 1 2 3))"
                     {:linters {:redundant-expression {:level :off}}})))
  (is (empty? (lint! "(do 1 '(do 1 2 3))"
                     {:linters {:redundant-expression {:level :off}}})))
  (is (not-empty (lint! "(fn [] (do :foo :bar))"
                        {:linters {:redundant-expression {:level :off}}})))
  (is (empty? (lint! "#(do :foo)")))
  (is (empty? (lint! "#(do {:a %})")))
  (is (empty? (lint! "#(do)")))
  (is (empty? (lint! "#(do :foo :bar)"
                     {:linters {:redundant-expression {:level :off}}})))
  (is (empty? (lint! "#(do (prn %1 %2 true) %1)")))
  (is (empty? (lint! "(let [x (do (println 1) 1)] x)")))
  (is (empty? (lint! "(let [_ nil]
  #?(:cljs
     (do
       (println 1)
       (println 2))
     :clj (println 3)))
"
                     "--lang" "cljc"))))

(deftest cljc-test
  (assert-submaps
   '({:file "corpus/cljc/datascript.cljc", :row 9, :col 1}
     {:file "corpus/cljc/test_cljc.cljc", :row 13, :col 9}
     {:file "corpus/cljc/test_cljc.cljc", :row 14, :col 10}
     {:file "corpus/cljc/test_cljc.cljc", :row 21, :col 1}
     {:file "corpus/cljc/test_cljc.cljs", :row 5, :col 1}
     {:file "corpus/cljc/test_cljc_from_clj.clj", :row 5, :col 1}
     {:file "corpus/cljc/test_cljs.cljs", :row 5, :col 1}
     {:file "corpus/cljc/test_cljs.cljs", :row 6, :col 1})
   (lint! (io/file "corpus" "cljc")))
  (assert-submaps2 '({:file "corpus/spec/alpha.cljc", :row 2, :col 29, :level :info, :message "Unresolved excluded var: def"}
                     {:file "corpus/spec/alpha.cljs", :row 2, :col 29, :level :info, :message "Unresolved excluded var: def"}
                     {:file "corpus/spec/alpha.cljs", :row 6, :col 1, :level :error, :message "spec.alpha/def is called with 2 args but expects 3"})
                   (lint! (io/file "corpus" "spec")))
  (is (empty? (lint! "(defn foo [#?(:clj s :default s)]) (foo 1)"
                     "--lang" "cljc")))
  (is (empty? (lint! "(defn foo [_x _y]) (foo 1 #uuid \"00000000-0000-0000-0000-000000000000\")"
                     "--lang" "cljc")))
  (is (empty? (lint! "(def ^{#?@(:clj [:deprecated \"deprecation message\"])} my-deprecated-var :bla)"
                     "--lang" "cljc")))
  (is (empty? (lint! "^#?(:clj :a :cljsr :b) [1 2 3]"
                     "--lang" "cljc")))
  (assert-submaps [{:row 1, :col 1, :level :error, :message "Reader conditionals are only allowed in .cljc files"}]
                  (lint! "#?(:clj 1)" "--lang" "clj"))
  (assert-submaps2 [{:file "<stdin>",
                     :row 1,
                     :col 8,
                     :level :warning,
                     :message "#_ with unmatched reader conditional discards the next form [cljs]"}
                    {:file "<stdin>",
                     :row 1,
                     :col 19,
                     :level :error,
                     :message "Expected: number, received: keyword. [clj]"}]
                   (lint! "(+ 1 #_#?(:clj 2) :three 4)"
                          {:linters {:type-mismatch {:level :error}}
                           :output {:langs true}}
                          "--lang" "cljc")))

(deftest exclude-clojure-test
  (let [linted (lint! (io/file "corpus" "exclude_clojure.clj"))]
    (assert-submaps
     '({:file "corpus/exclude_clojure.clj"
        :row 6
        :col 29
        :level :info
        :message "Unused excluded var: get"}
       {:file "corpus/exclude_clojure.clj",
        :row 12,
        :col 1,
        :level :error,
        :message "clojure.core/get is called with 4 args but expects 2"})
     linted)))

(deftest private-call-test
  (assert-submaps
   '({:file "corpus/private/private_calls.clj", :row 2, :col 49, :level :error, :message "#'private.private-defs/private is private"}
     {:file "corpus/private/private_calls.clj", :row 4, :col 1, :level :error, :message "#'private.private-defs/private is private"}
     {:file "corpus/private/private_calls.clj", :row 5, :col 1, :level :error, :message "#'private.private-defs/private-by-meta is private"}
     {:file "corpus/private/private_calls.clj", :row 6, :col 6, :level :error, :message "#'private.private-defs/private is private"})
   (lint! (io/file "corpus" "private")))
  (assert-submaps
   '({:file "<stdin>", :row 6, :col 1, :level :error, :message "#'foo/foo is private"})
   (lint! "(ns foo) (defn- foo [])
(defmacro blah [] `foo) ;; using it in syntax quote should mark private var as used

(ns bar (:require [foo]))
`foo/foo ;; this doesn't use the private var, it only uses the ns alias
foo/foo ;; this does use the private var
#'foo/foo ;; this is fine
(var foo/foo) ;; this is also fine
"))
  (assert-submaps2
   '({:file "corpus/my/project/foo.clj", :row 3, :col 8, :level :warning, :message "Unused private var my.project.foo/bar"})
   (lint! [(io/file "corpus" "data_readers.clj")
           (io/file "corpus" "my" "project" "foo.clj")])))

(deftest read-error-test
  (testing "when an error happens in one file, the other file is still linted"
    (let [linted (lint! (io/file "corpus" "read_error"))]
      (assert-submaps
       '({:file "corpus/read_error/error.clj",
          :row 1,
          :col 1,
          :level :error,
          :message "Found an opening ( with no matching )"}
         {:file "corpus/read_error/error.clj"
          :row 2,
          :col 1,
          :level :error,
          :message "Expected a ) to match ( from line 1"}
         {:file "corpus/read_error/ok.clj",
          :row 6,
          :col 1,
          :level :error,
          :message "read-error.ok/foo is called with 1 arg but expects 0"})
       linted))))

(deftest nested-namespaced-maps-test
  (assert-submaps
   '({:file "corpus/nested_namespaced_maps.clj",
      :row 9,
      :col 1,
      :level :error,
      :message
      "nested-namespaced-maps/test-fn is called with 2 args but expects 1"}
     {:file "corpus/nested_namespaced_maps.clj",
      :row 11,
      :col 12,
      :level :error,
      :message "duplicate key :a"})
   (lint! (io/file "corpus" "nested_namespaced_maps.clj")))
  (is (empty? (lint! "(meta ^#:foo{:a 1} {})"))))

(deftest exit-code-test
  (with-out-str
    (testing "the exit code is 0 when no errors are detected"
      (is (zero? (with-in-str "(defn foo []) (foo)" (main "--lint" "-")))))
    (testing "the exit code is 2 when warning are detected"
      (is (= 2 (with-in-str "(do (do 1))" (main "--lint" "-")))))
    (testing "the exit code is 1 when errors are detected"
      (is (= 3 (with-in-str "(defn foo []) (foo 1)" (main "--lint" "-")))))))

(deftest exit-code-with-fail-level-test
  (with-out-str
    (testing "the exit code is 0 when fail-level is explicitly set to warning and no errors are detected"
      (is (zero? (with-in-str "(defn foo []) (foo)" (main "--fail-level" "warning" "--lint" "-")))))
    (testing "the exit code is 2 when fail-level is warning and warnings are detected"
      (is (= 2 (with-in-str "(do (do 1))" (main "--fail-level" "warning" "--lint" "-")))))
    (testing "the exit code is 3 when fail-level is error and errors are detected"
      (is (= 3 (with-in-str "(defn foo []) (foo 1)" (main "--fail-level" "error" "--lint" "-")))))))

(deftest report-level-test
  (testing "findings are reported when they are above report-level"
    (let [lines (str/split-lines
                 (with-out-str
                   (with-in-str "(defn foo [x] :foo)"
                     (main "--lint" "-" "--report-level" "info"))))]
      (is (= 2 (count lines)))
      (is (= "<stdin>:1:12: warning: unused binding x" (first lines)))
      (testing "and summary is included"
        (is (re-matches #"linting took \d+ms, errors: 0, warnings: 1" (last lines))))))
  (testing "findings are reported when they match report-level"
    (let [lines (str/split-lines
                 (with-out-str
                   (with-in-str "(defn foo [x] :foo)"
                     (main "--lint" "-" "--report-level" "warning"))))]
      (is (= 2 (count lines)))
      (is (= "<stdin>:1:12: warning: unused binding x" (first lines)))
      (testing "and summary is included"
        (is (re-matches #"linting took \d+ms, errors: 0, warnings: 1" (last lines))))))
  (testing "findings are omitted if they are below report-level"
    (let [lines (str/split-lines
                 (with-out-str
                   (with-in-str "(defn foo [x] :foo)"
                     (main "--lint" "-" "--report-level" "error"))))]
      (is (= 1 (count lines)))
      (testing "and summary is omitted"
        (is (re-matches #"linting took \d+ms, errors: 0" (last lines))))))
  (with-out-str
    (testing "shows help when report-level is not recognised"
      (let [output (with-out-str
                     (with-in-str "(defn foo [x] :foo)"
                       (main "--lint" "-" "--report-level" "not-a-level")))]
        (is (re-find #"--report-level <level>: minimum severity for which to report." output))))))

(deftest cond-test
  (doseq [lang [:clj :cljs :cljc]]
    (testing (str "lang: " lang)
      (assert-submaps
       '({:row 2,
          :col 29,
          :level :info
          :message "Unused excluded var: cond"}
         {:row 9,
          :col 3,
          :level :warning}
         {:row 16,
          :col 3,
          :level :warning})
       (lint! (io/file "corpus" (str "cond_without_else." (name lang)))))
      (assert-submaps
       '({:file "<stdin>",
          :row 1,
          :col 1,
          :level :error,
          :message "cond requires even number of forms"})
       (lint! "(cond 1 2 3)" "--lang" (name lang)))))
  (assert-submaps
   '({:file "corpus/cond_without_else/core.cljc",
      :row 6,
      :col 21,
      :level :warning}
     {:file "corpus/cond_without_else/core.cljs",
      :row 3,
      :col 7,
      :level :warning})
   (lint! [(io/file "corpus" "cond_without_else" "core.cljc")
           (io/file "corpus" "cond_without_else" "core.cljs")])))

(deftest cljs-core-macro-test
  (assert-submap '{:file "<stdin>",
                   :row 1,
                   :col 1,
                   :level :error,
                   :message "cljs.core/for is called with 4 args but expects 2"}
                 (first (lint! "(for [x []] 1 2 3)" "--lang" "cljs"))))

(deftest cljs-await-test
  (testing "await inside ^:async defn is allowed"
    (is (empty? (lint! "(defn ^:async f [] (await (js/Promise.resolve 1)))"
                       "--lang" "cljs"))))
  (testing "await inside non-async defn is flagged"
    (assert-submap '{:file "<stdin>",
                     :row 1,
                     :col 12,
                     :level :error,
                     :message "Use of await is only allowed in functions with ^:async metadata."}
                   (first (lint! "(defn f [] (await 1))" "--lang" "cljs"))))
  (testing "await inside nested non-async fn within ^:async defn is flagged"
    (assert-submap '{:file "<stdin>",
                     :level :error,
                     :message "Use of await is only allowed in functions with ^:async metadata."}
                   (first (lint! "(defn ^:async f [] (fn [] (await 1)))"
                                 "--lang" "cljs"))))
  (testing "await inside ^:async fn form is allowed"
    (is (empty? (lint! "(fn ^:async f [] (await 1))" "--lang" "cljs"))))
  (testing "await inside fn with ^:async on the fn symbol is allowed"
    (is (empty? (lint! "((^:async fn [] (await 1)))" "--lang" "cljs"))))
  (testing "clojure agent await is not flagged"
    (is (empty? (lint! "(defn f [] (await (agent 1)))" "--lang" "clj"))))
  (testing "await from non-cljs.core namespace is not flagged"
    (is (empty? (lint! "(ns foo (:require [other.ns :refer [await]])) (defn f [] (await 1))"
                       "--lang" "cljs"))))
  (testing "await as local binding is not flagged"
    (is (empty? (lint! "(defn f [await] (await 1))" "--lang" "cljs")))))

(deftest cljs-misplaced-async-metadata-test
  (testing "^:async on defn argument vector is flagged, suggests the name only"
    (assert-submap '{:file "<stdin>",
                     :row 1,
                     :col 17,
                     :level :warning,
                     :message "Misplaced ^:async metadata: expected on fn name instead"}
                   (first (lint! "(defn f ^:async [] 1)" "--lang" "cljs"))))
  (testing "^:async on fn argument vector is flagged, suggests name or fn sym"
    (assert-submap '{:level :warning,
                     :message "Misplaced ^:async metadata: expected on fn name or fn sym instead"}
                   (first (lint! "(fn ^:async [] 1)" "--lang" "cljs"))))
  (testing "^:async on one arity of a multi-arity fn is flagged"
    (assert-submap '{:level :warning,
                     :message "Misplaced ^:async metadata: expected on fn name instead"}
                   (first (lint! "(defn f (^:async [] 1) ([x] x))" "--lang" "cljs"))))
  (testing "^:async on the whole fn form is flagged"
    (assert-submap '{:level :warning,
                     :message "Misplaced ^:async metadata: expected on fn name or fn sym instead"}
                   (first (lint! "(def f ^:async (fn [] 1))" "--lang" "cljs"))))
  (testing "^:async on the function name is not flagged"
    (is (empty? (lint! "(defn ^:async f [] 1)" "--lang" "cljs")))
    (is (empty? (lint! "(fn ^:async f [] 1)" "--lang" "cljs"))))
  (testing "^:async on argument vector in clj is not flagged"
    (is (empty? (lint! "(defn f ^:async [] 1)" "--lang" "clj")))))

(deftest built-in-test
  (is (= {:file "<stdin>",
          :row 1,
          :col 1,
          :level :error,
          :message "clojure.core/select-keys is called with 1 arg but expects 2"}
         (first (lint! "(select-keys 1)" "--lang" "clj"))))
  (is (= {:file "<stdin>",
          :row 1,
          :col 1,
          :level :error,
          :message "cljs.core/select-keys is called with 1 arg but expects 2"}
         (first (lint! "(select-keys 1)" "--lang" "cljs"))))
  (is (= {:file "<stdin>",
          :row 1,
          :col 1,
          :level :error,
          :message "cljs.core/select-keys is called with 1 arg but expects 2"}
         (first (lint! "(select-keys 1)" "--lang" "cljc"))))
  (assert-submap {:file "<stdin>",
                  :row 2,
                  :col 5,
                  :level :error,
                  :message "clojure.test/successful? is called with 3 args but expects 1"}
                 (first (lint! "(ns my-cljs (:require [clojure.test :refer [successful?]]))
    (successful? 1 2 3)" "--lang" "clj")))
  (assert-submap {:file "<stdin>",
                  :row 2,
                  :col 5,
                  :level :error,
                  :message "cljs.test/successful? is called with 3 args but expects 1"}
                 (first (lint! "(ns my-cljs (:require [cljs.test :refer [successful?]]))
    (successful? 1 2 3)" "--lang" "cljs")))
  (assert-submap {:file "<stdin>",
                  :row 2,
                  :col 5,
                  :level :error,
                  :message
                  "clojure.set/difference is called with 0 args but expects 1, 2 or more"}
                 (first (lint! "(ns my-cljs (:require [clojure.set :refer [difference]]))
    (difference)" "--lang" "clj")))
  (assert-submap {:file "<stdin>",
                  :row 2,
                  :col 5,
                  :level :error,
                  :message
                  "clojure.set/difference is called with 0 args but expects 1, 2 or more"}
                 (first (lint! "(ns my-cljs (:require [clojure.set :refer [difference]]))
    (difference)" "--lang" "cljs"))))

#_(deftest built-in-java-test
    (is (= {:file "<stdin>",
            :row 1,
            :col 1,
            :level :error,
            :message "java.lang.Thread/sleep is called with 3 args but expects 1 or 2"}
           (first (lint! "(Thread/sleep 1 2 3)" "--lang" "clj"))))
    (is (= {:file "<stdin>",
            :row 1,
            :col 1,
            :level :error,
            :message "java.lang.Thread/sleep is called with 3 args but expects 1 or 2"}
           (first (lint! "(java.lang.Thread/sleep 1 2 3)" "--lang" "clj"))))
    (is (= {:file "<stdin>",
            :row 1,
            :col 1,
            :level :error,
            :message "java.lang.Math/pow is called with 3 args but expects 2"}
           (first (lint! "(Math/pow 1 2 3)" "--lang" "clj"))))
    (is (= {:file "<stdin>",
            :row 1,
            :col 1,
            :level :error,
            :message "java.math.BigInteger/valueOf is called with 3 args but expects 1"}
           (first (lint! "(BigInteger/valueOf 1 2 3)" "--lang" "clj"))))
    (assert-submap {:message #"java.lang.Thread"}
                   (first (lint! "(java.lang.Thread/sleep 1 2 3)"
                                 "--lang" "cljs")))
    (is (= {:file "<stdin>",
            :row 1,
            :col 9,
            :level :error,
            :message "java.lang.Thread/sleep is called with 3 args but expects 1 or 2"}
           (first (lint! "#?(:clj (java.lang.Thread/sleep 1 2 3))" "--lang" "cljc")))))

(deftest resolve-core-ns-test
  (assert-submap '{:file "<stdin>",
                   :row 1,
                   :col 1,
                   :level :error,
                   :message "clojure.core/vec is called with 0 args but expects 1"}
                 (first (lint! "(clojure.core/vec)" "--lang" "clj")))
  (assert-submap '{:file "<stdin>",
                   :row 1,
                   :col 1,
                   :level :error,
                   :message "cljs.core/vec is called with 0 args but expects 1"}
                 (first (lint! "(cljs.core/vec)" "--lang" "cljs")))
  (assert-submap '{:file "<stdin>",
                   :row 1,
                   :col 1,
                   :level :error,
                   :message "cljs.core/vec is called with 0 args but expects 1"}
                 (first (lint! "(clojure.core/vec)" "--lang" "cljs"))))

(deftest override-test
  (doseq [lang [:clj :cljs]]
    (testing (str "lang: " (name lang))
      (assert-submaps
       [{:file "<stdin>",
         :row 1,
         :col 1,
         :level :error,
         :message (str (case lang
                         :clj "clojure"
                         :cljs "cljs") ".core/quote is called with 3 args but expects 1")}]
       (lint! "(quote 1 2 3)" "--lang" (name lang)))))
  (is (empty? (lint! "(cljs.core/array 1 2 3)" "--lang" "cljs"))))

(deftest cljs-clojure-ns-alias-test
  (assert-submap '{:file "<stdin>",
                   :row 2,
                   :col 1,
                   :level :error,
                   :message "cljs.test/do-report is called with 3 args but expects 1"}
                 (first (lint! "(ns foo (:require [clojure.test :as t]))
(t/do-report 1 2 3)" "--lang" "cljs"))))

(deftest prefix-libspec-test
  (assert-submaps
   '({:col 14
      :file "corpus/prefixed_libspec.clj"
      :level :error
      :message "Prefix lists can only have two levels."
      :row 11}
     {:file "corpus/prefixed_libspec.clj",
      :row 14,
      :col 1,
      :level :error,
      :message "foo.bar.baz/b is called with 0 args but expects 1"}
     {:file "corpus/prefixed_libspec.clj",
      :row 15,
      :col 1,
      :level :error,
      :message "foo.baz/c is called with 0 args but expects 1"})
   (lint! (io/file "corpus" "prefixed_libspec.clj"))))

(deftest prefix-libspec-containing-periods-test
  (testing "when a lib name with a period is found"
    (is (= '({:col 32
              :file "<stdin>"
              :level :error
              :message "found lib name 'foo.bar' containing period with prefix 'clj-kondo.impl.analyzer'. lib names inside prefix lists must not contain periods."
              :row 3})
           (lint! "(ns baz
                   (:require [clj-kondo.impl.analyzer
                              [foo.bar :as qux]]))"
                  {:linters {:unused-namespace {:level :off}}}))))
  (testing "when multiple lib names with periods are found"
    (is (= '({:col 32
              :file "<stdin>"
              :level :error
              :message "found lib name 'babashka.quux' containing period with prefix 'clj-kondo.impl.analyzer'. lib names inside prefix lists must not contain periods."
              :row 3}
             {:col 32
              :file "<stdin>"
              :level :error
              :message "found lib name 'foo.bar' containing period with prefix 'clj-kondo.impl.analyzer'. lib names inside prefix lists must not contain periods."
              :row 4})
           (lint! "(ns baz
                   (:require [clj-kondo.impl.analyzer
                              [babashka.quux :as qux]
                              [foo.bar :as quux]]))"
                  {:linters {:unused-namespace {:level :off}}}))))
  (testing "when a lib name with periods is a simple symbol"
    (is (= '({:col 31
              :file "<stdin>"
              :level :error
              :message "found lib name 'foo.bar' containing period with prefix 'clj-kondo.impl.analyzer'. lib names inside prefix lists must not contain periods."
              :row 3})
           (lint! "(ns baz
                   (:require [clj-kondo.impl.analyzer
                              foo.bar]))"
                  {:linters {:unused-namespace {:level :off}}})))))

(deftest rename-test
  (testing "the renamed function isn't available under the referred name"
    (assert-submaps
     '({:file "<stdin>",
        :row 2,
        :col 11,
        :level :error,
        :message "clojure.string/includes? is called with 1 arg but expects 2"})
     (lint! "(ns foo (:require [clojure.string :refer [includes?] :rename {includes? i}]))
          (i \"str\")
          (includes? \"str\")")))
  (assert-submaps
   '({:file "corpus/rename.cljc"
      :row 2
      :col 58
      :level :info
      :message "Unused excluded var: conj"}
     {:file "corpus/rename.cljc",
      :row 4,
      :col 9,
      :level :error,
      :message
      "clojure.core/update is called with 0 args but expects 3, 4, 5, 6 or more"}
     {:file "corpus/rename.cljc",
      :row 5,
      :col 10,
      :level :error,
      :message
      "clojure.core/update is called with 0 args but expects 3, 4, 5, 6 or more"}
     {:file "corpus/rename.cljc",
      :row 6,
      :col 9,
      :level :error,
      :message "Unresolved symbol: conj"}
     {:file "corpus/rename.cljc",
      :row 7,
      :col 10,
      :level :error,
      :message "Unresolved symbol: conj"}
     {:file "corpus/rename.cljc",
      :row 8,
      :col 10,
      :level :error,
      :message "Unresolved symbol: join"}
     {:file "corpus/rename.cljc",
      :row 9,
      :col 11,
      :level :error,
      :message "Unresolved symbol: join"}
     {:file "corpus/rename.cljc",
      :row 10,
      :col 9,
      :level :error,
      :message "clojure.string/join is called with 0 args but expects 1 or 2"}
     {:file "corpus/rename.cljc",
      :row 11,
      :col 10,
      :level :error,
      :message "clojure.string/join is called with 0 args but expects 1 or 2"})
   (lint! (io/file "corpus" "rename.cljc")
          '{:linters {:unresolved-symbol {:level :error}}})))

(deftest refer-all-rename-test
  (testing ":require with :refer :all and :rename"
    (assert-submaps '({:file "corpus/refer_all.clj",
                       :row 15,
                       :col 1,
                       :level :error,
                       :message "funs/foo is called with 0 args but expects 1"}
                      {:file "corpus/refer_all.clj",
                       :row 16,
                       :col 1,
                       :level :error,
                       :message "funs/bar is called with 0 args but expects 1"})
                    (lint! (io/file "corpus" "refer_all.clj")
                           {:linters {:unresolved-var {:level :off}}}))
    (assert-submaps '({:file "corpus/refer_all.cljs",
                       :row 8,
                       :col 1,
                       :level :error,
                       :message "macros/foo is called with 0 args but expects 1"})
                    (lint! (io/file "corpus" "refer_all.cljs")))))

(deftest alias-test
  (testing "Safely handles empty alias call"
    (assert-submaps2
     [{:file "<stdin>"
       :row 1
       :col 10
       :level :error
       :message "clojure.core/alias is called with 0 args but expects 2"}]
     (lint! "(ns foo) (alias)")))
  (assert-submap
   '{:file "<stdin>",
     :row 1,
     :col 35,
     :level :error,
     :message "clojure.core/select-keys is called with 0 args but expects 2"}
   (first (lint! "(ns foo) (alias 'c 'clojure.core) (c/select-keys)")))
  (is (empty? (lint! "
(require 'bar 'foo)

(alias (quote f) (quote foo))
(alias (quote b) (quote bar))

(f/inc)
(b/inc)
"))))

(deftest reduce-without-init-test
  (testing "when enabled, warn on two argument usage of reduce"
    (assert-submaps
     '({:file "<stdin>",
        :row 1,
        :col 1,
        :level :warning,
        :message "Reduce called without explicit initial value."})
     (lint! "(reduce max [])"
            {:linters {:reduce-without-init {:level :warning}}}))
    (is (empty? (lint! "(reduce + [1 2 3])"
                       {:linters {:reduce-without-init {:level :warning}}})))
    (is (empty? (lint! "(reduce max 0 [1 2 3])"
                       {:linters {:reduce-without-init {:level :warning}}})))
    (is (empty? (lint! "(reduce + [1 2 3])")))
    (is (empty? (lint! "(reduce max [])"
                       '{:linters {:reduce-without-init {:level :warning
                                                         :exclude [clojure.core/max]}}})))))

(deftest case-test
  (testing "case dispatch values should not be linted as function calls"
    (assert-submaps
     '({:file "corpus/case.clj",
        :row 7,
        :col 3,
        :level :error,
        :message "clojure.core/filter is called with 3 args but expects 1 or 2"}
       {:file "corpus/case.clj",
        :row 9,
        :col 3,
        :level :error,
        :message "clojure.core/filter is called with 3 args but expects 1 or 2"}
       {:file "corpus/case.clj",
        :row 14,
        :col 3,
        :level :error,
        :message "clojure.core/filter is called with 3 args but expects 1 or 2"}
       {:file "corpus/case.clj",
        :row 15,
        :col 3,
        :level :error,
        :message "clojure.core/odd? is called with 2 args but expects 1"})
     (lint! (io/file "corpus" "case.clj")
            {:linters {:unresolved-symbol {:level :error}}})))
  (testing "no false positive when using unquoted symbols"
    (is (empty? (lint! "
(case 'str/join str/join :foo)
(let [x 'y] (case x y 1 2))"
                       {:linters {:unresolved-symbol {:level :error}}}))))
  (testing "no false positive when using defn in case list dispatch"
    (is (empty? (lint! "(let [x 1] (case x (defn select-keys) 1 2))"
                       {:linters {:unresolved-symbol {:level :error}}}))))
  (testing "case dispatch vals are analyzed"
    (is (empty? (lint! "(require '[clojure.string :as str] (case 10 ::str/foo 11))"
                       {:linters {:unresolved-symbol {:level :error}
                                  :unused-namespace {:level :error}}}))))
  (testing "CLJS constant"
    ;; More info on this: https://blog.fikesfarm.com/posts/2015-06-15-clojurescript-case-constants.html
    (assert-submaps
     '({:file "<stdin>", :row 1, :col 24, :level :error, :message "Unused private var user/x"})
     (lint! "(def ^:private ^:const x 2) (case 1 x :yeah)"
            {:linters {:unused-private-var {:level :error}}}))
    (is (empty?
         (lint! "(def ^:private ^:const x 2) (case 1 x :yeah)"
                {:linters {:unused-private-var {:level :error}}}
                "--lang" "cljs"))))
  (testing "quoted case test constant"
    (assert-submaps
     '({:file "<stdin>",
        :row 1,
        :col 10,
        :level :warning,
        :message "Case test is compile time constant and should not be quoted."})
     (lint! "(case 'x 'a 1 b 0)")))
  (testing "duplicate case test constant"
    (assert-submaps
     '({:file "<stdin>",
        :row 1,
        :col 14,
        :level :error,
        :message "Duplicate case test constant: :a"}
       {:file "<stdin>",
        :row 1,
        :col 24,
        :level :error,
        :message "Duplicate case test constant: :a"})
     (lint! "(case f :a 2 :a 3 :b 1 :a 0)"))
    (assert-submaps
     '({:file "<stdin>",
        :row 1,
        :col 14,
        :level :error,
        :message "Duplicate case test constant: :a"})
     (lint! "(case f :a 2 :a 3 :b 1 :default)"))
    (assert-submaps
     '({:file "<stdin>",
        :row 3,
        :col 3,
        :level :error,
        :message "Duplicate case test constant: :bar"}
       {:file "<stdin>",
        :row 4,
        :col 3,
        :level :error,
        :message "Duplicate case test constant: :bar"})
     (lint! "(case x
  (:foo :bar) :yolo
  :bar :hello
  :bar :hi)"))
    (assert-submaps
     '({:file "<stdin>",
        :row 2,
        :col 6,
        :level :error,
        :message "Duplicate case test constant: a"}
       {:file "<stdin>",
        :row 3,
        :col 3,
        :level :error,
        :message "Duplicate case test constant: a"})
     (lint! "(case x
  (a a) 1
  a 1
  1)"))
    (is (empty? (lint! "(case 0 :a 1 :a)")))
    (is (empty? (lint! "(case f :a 1 :b 2)")))
    (is (empty? (lint! "(case f :a 1 :b 2 :a)")))))

(deftest symbol-case-test-constant
  (assert-submaps
   [{:file "<stdin>", :row 1, :col 9, :level :warning, :message "Case test symbol is compile time constant and is never evaluated."}
    {:file "<stdin>", :row 1, :col 13, :level :warning, :message "Case test symbol is compile time constant and is never evaluated."}]
   (lint! "(case 1 x 1 y 2)" {:linters {:case-symbol-test {:level :warning}}}))
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 10, :level :warning, :message "Case test symbol is compile time constant and is never evaluated."}
     {:file "<stdin>", :row 1, :col 12, :level :warning, :message "Case test symbol is compile time constant and is never evaluated."})
   (lint! "(case 1 (x y) 2)" {:linters {:case-symbol-test {:level :warning}}}))
  (assert-submaps
   []
   (lint! "#_{:clj-kondo/ignore [:case-symbol-test]}
           (case 1 x 1 y 2)" {:linters {:case-symbol-test {:level :warning}}})))

(deftest local-bindings-test
  (testing "user metadata cannot overwrite the binding's own fields (:name, :filename)"
    (assert-submaps
     '({:file "<stdin>", :row 1, :col 46, :level :warning, :message "unused binding x"})
     (lint! "(let [^{:name \"hacked\" :filename \"evil.clj\"} x 1] nil)"
            {:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "(fn [select-keys] (select-keys))")))
  (is (empty? (lint! "(fn [[select-keys x y z]] (select-keys))")))
  (is (empty? (lint! "(fn [{:keys [:select-keys :b]}] (select-keys))")))
  (is (empty? (lint! "(defn foo [{:keys [select-keys :b]}]
    (let [x 1] (select-keys)))")))
  (is (seq (lint! "(defn foo ([select-keys]) ([x y] (select-keys)))")))
  (is (empty? (lint! "(if-let [select-keys (fn [])] (select-keys) :bar)")))
  (is (empty? (lint! "(when-let [select-keys (fn [])] (select-keys))")))
  (is (empty? (lint! "(fn foo [x] (foo x))")))
  (is (empty? (lint! "(fn select-keys [x] (select-keys 1))")))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 13,
      :level :error,
      :message "foo is called with 3 args but expects 1"})
   (lint! "(fn foo [x] (foo 1 2 3))"))
  (is (empty? (lint! "(fn foo ([x] (foo 1 2)) ([x y]))")))
  (assert-submaps
   '({:message "f is called with 3 args but expects 0"})
   (lint! "(let [f (fn [])] (f 1 2 3))"))
  (assert-submaps
   '({:message "f is called with 3 args but expects 0"})
   (lint! "(let [f #()] (f 1 2 3))"))
  (assert-submaps
   '({:message "f is called with 0 args but expects 1 or more"})
   (lint! "(let [f #(apply println % %&)] (f))"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 19,
      :level :error,
      :message "fn is called with 1 arg but expects 0"})
   (lint! "(let [fn (fn [])] (fn 1))"))
  (is (empty? (lint! "(let [f #(apply println % %&)] (f 1))")))
  (is (empty? (lint! "(let [f #(apply println % %&)] (f 1 2 3 4 5 6))")))
  (is (empty? (lint! "(fn ^:static meta [x] (when (instance? clojure.lang.IMeta x)
                       (. ^clojure.lang.IMeta x (meta))))")))
  (is (empty? (lint! "(doseq [fn [inc]] (fn 1))")))
  (is (empty?
       (lint! "(select-keys (let [x (fn [])] (x 1 2 3)) [])" "--config"
              "{:linters {:invalid-arity {:skip-args [clojure.core/select-keys]}
                          :unresolved-symbol {:level :off}}}")))
  (is (empty?
       (lint! "(defn foo [x {:keys [y] :or {y x}}] x y)"
              {:linters {:unresolved-symbol {:level :error}
                         :unused-binding {:level :warning}}})))
  (is (empty?
       (lint! "(defn foo [[x y] {:keys [:z] :or {z (+ x y)}}] z)"
              {:linters {:unresolved-symbol {:level :error}
                         :unused-binding {:level :warning}}}))))

(deftest let-test
  (assert-submap
   {:file "<stdin>",
    :row 1,
    :col 6,
    :level :error,
    :message "let binding vector requires even number of forms"}
   (first (lint! "(let [x 1 y])")))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 13,
      :level :error,
      :message "clojure.core/select-keys is called with 0 args but expects 2"})
   (lint! "(let [x 1 y (select-keys)])"))
  (is (empty? (lint! "(let [select-keys (fn []) y (select-keys)])")))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 19,
      :level :error,
      :message "f is called with 1 arg but expects 0"})
   (lint! "(let [f (fn []) y (f 1)])"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 18,
      :level :error,
      :message "f is called with 1 arg but expects 0"})
   (lint! "(let [f (fn [])] (f 1))"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 6,
      :level :error,
      :message #"vector"})
   (lint! "(let x 1)"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 1,
      :level :error,
      :message #"0 args"})
   (lint! "(let)"))
  (is (empty (lint! "(let [f (fn []) f (fn [_]) y (f 1)])")))
  (is (empty? (lint! "(let [err (fn [& msg])] (err 1 2 3))"))))

(deftest if-let-test
  (doseq [lang ["clj" "cljs"]]
    (assert-submaps
     '({:file "<stdin>",
        :row 1,
        :col 1,
        :level :error,
        :message #"if-let is called with 1 arg but expects 2 or 3"}
       {:file "<stdin>",
        :row 1,
        :col 9,
        :level :error,
        :message "if-let binding vector requires exactly 2 forms"})
     (lint! "(if-let [x 1 y 2])"))
    (assert-submaps
     '({:file "<stdin>", :row 1, :col 1, :level :error,
        :message #"if-let is called with 4 args but expects 2 or 3"}
       {:file "<stdin>", :row 1, :col 9, :level :error,
        :message "if-let binding vector requires exactly 2 forms"})
     (lint! "(if-let [x 1 y 2] x 1 2)"
            "--lang" lang))
    (assert-submaps
     '({:file "<stdin>",
        :row 1,
        :col 1,
        :level :error,
        :message #"if-let is called with 1 arg but expects 2 or 3"}
       {:file "<stdin>",
        :row 1,
        :col 9,
        :level :error,
        :message "if-let binding vector requires exactly 2 forms"})
     (lint! "(if-let [x 1 y])"
            "--lang" lang))
    (assert-submaps
     '({:file "<stdin>",
        :row 1,
        :col 1,
        :level :warning,
        :message "Missing else branch."})
     (lint! "(if-let [x 1] true)" "--lang" lang))
    (is (empty? (lint! "(if-let [{:keys [row col]} {:row 1 :col 2}] row 1)"
                       "--lang" lang)))))

(deftest if-some-test
  (doseq [lang ["clj" "cljs"]]
    (assert-submaps
     '({:file "<stdin>",
        :row 1,
        :col 1,
        :level :error,
        :message #"if-some is called with 1 arg but expects 2 or 3"}
       {:file "<stdin>",
        :row 1,
        :col 10,
        :level :error,
        :message "if-some binding vector requires exactly 2 forms"})
     (lint! "(if-some [x 1 y 2])" "--lang" lang))
    (assert-submaps
     '({:file "<stdin>",
        :row 1,
        :col 1,
        :level :error,
        :message #"if-some is called with 1 arg but expects 2 or 3"}
       {:file "<stdin>",
        :row 1,
        :col 10,
        :level :error,
        :message "if-some binding vector requires exactly 2 forms"})
     (lint! "(if-some [x 1 y])" "--lang" lang))
    (assert-submaps
     '({:file "<stdin>",
        :row 1,
        :col 1,
        :level :warning,
        :message "Missing else branch."})
     (lint! "(if-some [x 1] true)" "--lang" lang))
    (is (empty? (lint! "(if-some [{:keys [row col]} {:row 1 :col 2}] row 1)"
                       "--lang" lang)))))

(deftest when-let-test
  (assert-submap
   {:file "<stdin>",
    :row 1,
    :col 11,
    :level :error,
    :message "when-let binding vector requires exactly 2 forms"}
   (first (lint! "(when-let [x 1 y 2])")))
  (assert-submap
   {:file "<stdin>",
    :row 1,
    :col 11,
    :level :error,
    :message "when-let binding vector requires exactly 2 forms"}
   (first (lint! "(when-let [x 1 y])")))
  (is (empty? (lint! "(when-let [{:keys [:row :col]} {:row 1 :col 2}])"))))

(deftest config-test
  (is (empty?
       (lint! "(select-keys 1 2 3)" '{:linters {:invalid-arity {:level :off}}})))
  (is (empty?
       (lint! "(clojure.core/is-annotation? 1)" '{:linters {:private-call {:level :off}}})))
  (is (empty?
       (lint! "(def (def x 1))" '{:linters {:inline-def {:level :off}}})))
  (is (empty?
       (lint! "(do (do 1 2 3))" '{:linters {:redundant-do {:level :off}
                                            :redundant-expression {:level :off}}})))
  (is (empty?
       (lint! "(let [x 1] (let [y 2]))" '{:linters {:redundant-let {:level :off}}})))
  (is (empty?
       (lint! "(cond 1 2)" '{:linters {:cond-else {:level :off}}})))
  (when-not tu/native?
    (is (str/includes?
         (let [err (java.io.StringWriter.)]
           (binding [*err* err]
             (lint! (io/file "corpus") '{:output {:progress true}} "--config-dir" "corpus/.clj-kondo")
             (str err)))
         "...."))
    (doseq [fmt [:json :edn]]
      (is (not (str/includes?
                (with-out-str
                  (lint! (io/file "corpus")
                         {:output {:progress true :format fmt}}
                         "--config-dir" "corpus/.clj-kondo"))
                "....")))))
  (is (not (some #(str/includes? % "datascript")
                 (map :file (lint! (io/file "corpus")
                                   '{:output {:exclude-files ["datascript"]}}
                                   "--config-dir" "corpus/.clj-kondo")))))
  (is (not (some #(str/includes? % "datascript")
                 (map :file (lint! (io/file "corpus")
                                   '{:output {:include-files ["inline_def"]}}
                                   "--config-dir" "corpus/.clj-kondo")))))
  (is (str/starts-with?
       (with-out-str
         (with-in-str "(do 1)"
           (main "--lint" "-" "--config" (str '{:output {:pattern "{{LEVEL}}_{{filename}}_{{end-row}}"}
                                                :linters {:unresolved-symbol {:level :off}}}))))
       "WARNING_<stdin>_1"))
  (is (empty? (lint! "(comment (select-keys))" '{:skip-comments true
                                                 :linters {:unresolved-symbol {:level :off}}})))
  (assert-submap
   '({:file "<stdin>",
      :row 1,
      :col 16,
      :level :error,
      :message "user/foo is called with 2 args but expects 1"})
   (lint! "(defn foo [x]) (foo (comment 1 2 3) 2)" '{:skip-comments true}))
  (is (empty? (lint! "(ns foo (:require [foo.specs] [bar.specs])) (defn my-fn [x] x)"
                     '{:linters {:unused-namespace {:exclude [foo.specs bar.specs]}}})))
  (is (empty? (lint! "(ns foo (:require [foo.specs] [bar.specs])) (defn my-fn [x] x)"
                     '{:linters {:unused-namespace {:exclude [".*\\.specs$"]}}})))
  (is (empty? (lint! "(ns foo (:require [foo.specs] [bar.spex])) (defn my-fn [x] x)"
                     '{:linters {:unused-namespace {:exclude
                                                    [".*\\.specs$"
                                                     ".*\\.spex$"]}}}))))

(deftest skip-comments-test
  (is (= 1 (count
            (lint! "(comment (inc :foo))"
                   {:linters {:type-mismatch {:level :error}}}))))
  (is (empty? (lint! "(comment (inc :foo))"
                     {:skip-comments true
                      :linters {:type-mismatch {:level :error}}})))
  (is (= 1 (count (lint! "(ns foo {:clj-kondo/config {:skip-comments false}})
                          (comment (inc :foo))"
                         {:skip-comments true
                          :linters {:type-mismatch {:level :error}}})))))

(deftest replace-config-test
  (let [res (lint! "(let [x 1] (let [y 2]))" "--config" "^:replace {:linters {:redundant-let {:level :info}}}")]
    (is (every? #(identical? :info (:level %)) res))))

(deftest map-duplicate-keys-test
  (is (= '({:file "<stdin>", :row 1, :col 7, :level :error, :message "duplicate key :a"}
           {:file "<stdin>",
            :row 1,
            :col 10,
            :level :error,
            :message "clojure.core/select-keys is called with 1 arg but expects 2"}
           {:file "<stdin>", :row 1, :col 35, :level :error, :message "duplicate key :a"})
         (lint! "{:a 1 :a (select-keys 1) :c {:a 1 :a 2}}")))
  (is (= '({:file "<stdin>", :row 1, :col 6, :level :error, :message "duplicate key 1"}
           {:file "<stdin>",
            :row 1,
            :col 18,
            :level :error,
            :message "duplicate key \"foo\""})
         (lint! "{1 1 1 1 \"foo\" 1 \"foo\" 2}")))
  (is (empty? (lint! "
(ns foo
  (:require [foo.bar :as bar]))

(def foo {:bar/id \"asdf\"
          ::bar/id \"lkj\"})")))
  (is (= '({:col 15
            :file "<stdin>"
            :level :error
            :message "duplicate key (1 2)"
            :row 1})
         (lint! "'{[1 2] \"bar\" (1 2) 12}")))
  (is (= '({:col 22
            :file "<stdin>"
            :level :error
            :message "duplicate key (let [x 2] x)"
            :row 1})
         (lint! "{(let [x 2] x) \"bar\" (let [x 2] x) 12}")))
  (is (= '({:col 14
            :file "<stdin>"
            :level :error
            :message "duplicate key '(1 2)"
            :row 1})
         (lint! "{[1 2] \"bar\" '(1 2) 12}")))
  (is (= '({:col 20
            :file "<stdin>"
            :level :error
            :message "duplicate key #{1 3 :foo}"
            :row 1})
         (lint! "{#{1 :foo 3} \"bar\" #{1 3 :foo} 12}")))
  (is (= '({:col 23
            :file "<stdin>"
            :level :error
            :message "duplicate key #{1 'baz :foo}"
            :row 1})
         (lint! "{#{1 :foo 'baz} \"bar\" #{1 'baz :foo} 12}")))
  (is (= '({:col 23
            :file "<stdin>"
            :level :error
            :message "duplicate key #{1 'baz :foo}"
            :row 1})
         (lint! "{'#{1 :foo baz} \"bar\" #{1 'baz :foo} 12}")))
  (is (= '({:col 14
            :file "<stdin>"
            :level :error
            :message "duplicate key {1 2}"
            :row 1})
         (lint! "{{1 2} \"bar\" {1 2} 12}")))
  (is (= '({:col 24
            :file "<stdin>"
            :level :error
            :message "duplicate key {1 2 'foo :bar}"
            :row 1})
         (lint! "{'{1 2 foo :bar} \"bar\" {1 2 'foo :bar} 12}")))
  (is (= '({:col 37
            :file "<stdin>"
            :level :error
            :message "duplicate key '{1 {:foo #{3 4} bar (1 2)}}"
            :row 1})
         (lint! "{{1 {:foo #{3 4} 'bar [1 2]}} \"bar\" '{1 {:foo #{3 4} bar (1 2)}} 12}"))))

(deftest map-missing-value
  (is (= '({:file "<stdin>",
            :row 1,
            :col 7,
            :level :error,
            :message "missing value for key :b"})
         (lint! "{:a 1 :b}")))
  (is (= '({:file "<stdin>",
            :row 1,
            :col 14,
            :level :error,
            :message "missing value for key :a"})
         (lint! "(let [x {:a {:a }}] x)")))
  (is (= '({:file "<stdin>",
            :row 1,
            :col 15,
            :level :error,
            :message "missing value for key :a"})
         (lint! "(loop [x {:a {:a }}] x)")))
  (is (= '({:file "<stdin>",
            :row 1,
            :col 10,
            :level :error,
            :message "missing value for key :post"})
         (lint! "(fn [x] {:post} x)")))
  (assert-submaps
   '({:row 1, :col 22, :level :error, :message "missing value for key :c"})
   (lint! "(let [{:keys [:a :b] :c} {}] [a b])"))
  (testing "malformed map nested in set or map-key position reports location (issue #2811)"
    (assert-submaps
     '({:row 1, :col 4, :level :error, :message "missing value for key :oops"})
     (lint! "#{{:oops}}"))
    (assert-submaps
     '({:row 1, :col 3, :level :error, :message "missing value for key :badkey"})
     (lint! "{{:badkey} 123}"))
    (assert-submaps
     '({:row 1, :col 7, :level :error, :message "missing value for key :badval"})
     (lint! "{123 {:badval}}"))))

(deftest set-duplicate-keys-test
  (is (= '({:file "<stdin>",
            :row 1,
            :col 7,
            :level :error,
            :message "duplicate set element 1"})
         (lint! "#{1 2 1}")))
  (is (empty? (lint! "(let [foo 1] #{'foo foo})"))))

(deftest macroexpand-test
  (assert-submap
   {:file "<stdin>",
    :row 1,
    :col 8,
    :level :error,
    :message "clojure.core/select-keys is called with 1 arg but expects 2"}
   (first (lint! "(-> {} select-keys)")))
  (assert-submap
   {:file "<stdin>",
    :row 1,
    :col 8,
    :level :error,
    :message "clojure.core/select-keys is called with 1 arg but expects 2"}
   (first (lint! "(-> {} (select-keys))")))
  (assert-submap
   {:file "<stdin>",
    :row 1,
    :col 9,
    :level :error,
    :message "clojure.core/select-keys is called with 1 arg but expects 2"}
   (first (lint! "(->> {} select-keys)")))
  (assert-submap
   {:file "<stdin>",
    :row 1,
    :col 9,
    :level :error,
    :message "clojure.core/select-keys is called with 1 arg but expects 2"}
   (first (lint! "(->> {} (select-keys))")))
  (testing "cats"
    (is (seq (lint! "(ns foo (:require [cats.core :as m])) (m/->= (right {}) (select-keys))")))
    (is (seq (lint! "(ns foo (:require [cats.core :as m])) (m/->>= (right {}) (select-keys))"))))
  (testing "with CLJC"
    (is (empty? (lint! "(-> 1 #?(:clj inc :cljs inc))" "--lang" "cljc")))
    (assert-submaps2
     [{:row 1,
       :col 5,
       :level :error,
       :message "Expected: number, received: keyword."}]
     (lint! "(-> :foo #?(:clj (inc)))"
            {:linters {:type-mismatch {:level :error}}}
            "--lang" "cljc")))
  (testing "with type hints"
    (assert-submap
     {:file "<stdin>",
      :row 1,
      :col 60,
      :level :error,
      :message "clojure.string/includes? is called with 1 arg but expects 2"}
     (first (lint! "(ns foo (:require [clojure.string])) (-> \"foo\" ^String str clojure.string/includes?)")))
    (assert-submap
     {:file "<stdin>", :row 1, :col 12, :level :error, :message "duplicate key :a"}
     (first (lint! "(-> ^{:a 1 :a 2} [1 2 3])"
                        {:linters {:redundant-call {:level :off}}}))))
  (testing "macroexpansion of anon fn literal"
    (assert-submaps
     '({:file "<stdin>",
        :row 1,
        :col 2,
        :level :error,
        :message "clojure.core/select-keys is called with 1 arg but expects 2"})
     (lint! "#(select-keys %)"))
    (is (empty? (lint! "(let [f #(apply println %&)] (f 1 2 3 4))")))
    (testing "fix for issue #181: the let in the expansion is resolved to clojure.core and not the custom let"
      (assert-submaps '({:file "<stdin>",
                         :row 2,
                         :col 41,
                         :level :error,
                         :message "missing value for key :a"})
                      (lint! "(ns foo (:refer-clojure :exclude [let]))
        (defmacro let [_]) #(println % {:a})")))))

(deftest schema-test
  (assert-submaps2
   '({:file "corpus/schema/calls.clj",
      :row 4,
      :col 1,
      :level :error,
      :message "#'schema.defs/verify-signature is private"}
     {:file "corpus/schema/calls.clj",
      :row 4,
      :col 1,
      :level :error,
      :message "schema.defs/verify-signature is called with 0 args but expects 3"}
     {:file "corpus/schema/defprotocol.clj",
      :row 36,
      :col 1,
      :level :error,
      :message "schema.defprotocol/->RecordSchema is called with 2 args but expects 1"}
     {:file "corpus/schema/defprotocol.clj",
      :row 37,
      :col 1,
      :level :error,
      :message "schema.defprotocol/map->RecordSchema is called with 2 args but expects 1"}
     {:file "corpus/schema/defprotocol.clj",
      :row 38,
      :col 1,
      :level :error,
      :message "schema.defprotocol/->RecordSchema is called with 0 args but expects 1"}
     {:file "corpus/schema/defs.clj",
      :row 10,
      :col 1,
      :level :error,
      :message "schema.defs/verify-signature is called with 2 args but expects 3"}
     {:file "corpus/schema/defs.clj",
      :row 12,
      :col 1,
      :level :error,
      :message "Invalid function body."}
     {:file "corpus/schema/defs.clj",
      :row 31,
      :col 14,
      :level :error,
      :message "missing value for key :b"}
     {:file "corpus/schema/defs.clj",
      :row 34
      :col 6
      :level
      :warning
      :message "Return schema should go before vector."}
     {:file "corpus/schema/defs.clj",
      :row 39,
      :col 7,
      :level :warning,
      :message "Return schema should go before arities."}
     {:file "corpus/schema/defs.clj",
      :row 43,
      :col 3,
      :level :error,
      :message
      "Function arguments should be wrapped in vector."}
     {:file "corpus/schema/defs.clj",
      :row 58,
      :col 3,
      :level :error,
      :message "Invalid function body."})
   (lint! (io/file "corpus" "schema")
          '{:linters {:unresolved-symbol {:level :error}}}))
  (is (empty? (lint! "(ns foo (:require [schema.core :refer [defschema]])) (defschema foo nil) foo"
                     '{:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(ns yyyy (:require [schema.core :as s]))
                      (s/fn my-identity :- s/Any
                        [x :- s/Any] x)"
                     '{:linters {:unresolved-symbol {:level :error}}}))))

(deftest defprotocol-schema-test
  (is (assert-submaps2
       '({:col 1,
          :file "corpus/schema/defprotocol.clj",
          :level :error,
          :message "schema.defprotocol/->RecordSchema is called with 2 args but expects 1",
          :row 36}
         {:col 1,
          :file "corpus/schema/defprotocol.clj",
          :level :error,
          :message
          "schema.defprotocol/map->RecordSchema is called with 2 args but expects 1",
          :row 37}
         {:col 1,
          :file "corpus/schema/defprotocol.clj",
          :level :error,
          :message "schema.defprotocol/->RecordSchema is called with 0 args but expects 1",
          :row 38})
       (lint! (io/file "corpus" "schema" "defprotocol.clj")))))

(deftest in-ns-test
  (assert-submaps
   '({:file "corpus/in-ns/base_ns.clj",
      :row 5,
      :col 1,
      :level :error,
      :message "in-ns.base-ns/foo is called with 3 args but expects 0"}
     {:file "corpus/in-ns/in_ns.clj",
      :row 5,
      :col 1,
      :level :error,
      :message "in-ns.base-ns/foo is called with 3 args but expects 0"})
   (lint! (io/file "corpus" "in-ns")))
  (assert-submap
   {:file "<stdin>",
    :row 1,
    :col 55,
    :level :error,
    :message "foo/foo-2 is called with 3 args but expects 0"}
   (first (lint! "(ns foo) (defn foo-1 [] (in-ns 'bar)) (defn foo-2 []) (foo-2 1 2 3)")))
  (is (empty? (lint! "(let [ns-name \"user\"] (in-ns ns-name))"
                     '{:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "(in-ns 'foo) (clojure.core/let [x 1])"
                     '{:linters {:unresolved-symbol {:level :error}}}))))

(deftest recur-test
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 15,
      :level :error,
      :message "recur argument count mismatch (expected 1, got 2)"})
   (lint! "(defn foo [x] (recur x x))"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 9,
      :level :error,
      :message "recur argument count mismatch (expected 1, got 2)"})
   (lint! "(fn [x] (recur x x))"))
  (is (empty? (lint! "(defn foo [x & xs] (recur x [x]))")))
  (is (empty? (lint! "(defn foo ([]) ([x & xs] (recur x [x])))")))
  (is (empty? (lint! "(fn ([]) ([x y & xs] (recur x x [x])))")))
  (is (empty? (lint! "(loop [x 1 y 2] (recur x y))")))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 17,
      :level :error,
      :message "recur argument count mismatch (expected 2, got 3)"})
   (lint! "(loop [x 1 y 2] (recur x y x))"))
  (is (empty? (lint! "(ns foo (:require [clojure.core.async :refer [go-loop]])) (go-loop [x 1] (recur 1))")))
  (is (empty? (lint! "(ns foo (:require [clojure.core.async :refer [go-loop]]))
                        (defn foo [x y] (go-loop [x nil] (recur 1)))")))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 74,
      :level :error,
      :message "recur argument count mismatch (expected 1, got 2)"})
   (lint! "(ns foo (:require [clojure.core.async :refer [go-loop]])) (go-loop [x 1] (recur 1 2))"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 85,
      :level :error,
      :message "recur argument count mismatch (expected 1, got 2)"})
   (lint! "(ns foo (:require-macros [cljs.core.async.macros :refer [go-loop]])) (go-loop [x 1] (recur 1 2))"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 78,
      :level :error,
      :message "recur argument count mismatch (expected 1, got 2)"})
   (lint! "(ns foo (:require-macros [cljs.core.async :refer [go-loop]])) (go-loop [x 1] (recur 1 2))"))
  (is (empty? (lint! "#(recur)")))
  (is (empty? (lint! "(ns foo (:require [clojure.core.async :refer [thread]])) (thread (recur))")))
  (is (empty? (lint! "(ns clojure.core.async) (defmacro thread [& body]) (thread (when true (recur)))")))
  (is (empty? (lint! "(fn* ^:static cons [x seq] (recur 1 2))")))
  (is (empty? (lint! "
(defprotocol IFoo (-foo [_]))
(defrecord Foo [] IFoo (-foo [_]
                         (let [_f (fn [x] (recur x))]
                           (recur))))
(deftype FooType [] java.lang.Runnable (run [_]
                                         (let [_f (fn [x] (recur x))]
                                           (recur))))
(reify IFoo (-foo [_] (let [_f (fn [x] (recur x))]
                       (loop [x 1] (recur x))
                       (recur))))
(extend-protocol
    IFoo
  Number
  (-foo [this]
    (recur this)))

(extend-type
    Number
  IFoo
  (-foo [this]
    (recur this)))")))
  (is (empty? (lint! "(defrecord Foo [] clojure.lang.ILookup (valAt [_ _] (letfn [(_foo [_x] (recur 1))])))"))))

(deftest lint-as-test
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 93,
      :level :error,
      :message "foo/foo is called with 3 args but expects 1"})
   (lint! "(ns foo) (defmacro my-defn [name args & body] `(defn ~name ~args ~@body)) (my-defn foo [x]) (foo 1 2 3)"
          '{:lint-as {foo/my-defn clojure.core/defn}}))
  (assert-submaps2
   '({:file "<stdin>", :row 1, :col 87, :level :warning, :message "Unused private var foo/foo"})
   (lint! "(ns foo) (defmacro my-defn- [name args & body] `(defn- ~name ~args ~@body)) (my-defn- foo [])"
          '{:lint-as {foo/my-defn- clojure.core/defn-}}))
  (assert-submaps2
   '({:file "<stdin>", :row 1, :col 38, :level :warning, :message "Unused private var foo/foo"})
   (lint! "(ns foo (:require [bar])) (bar/defn- foo [])"
          '{:lint-as {bar/defn- schema.core/defn}}))
  (assert-submaps2
   '[{:level :warning, :message #"fully qualified symbol"}]
   (do (require '[clj-kondo.impl.config] :reload)
       (lint! "(require '[foo.bar]) (foo.bar/when-let)" '{:lint-as {foo.bar/when-let when-let}})))
  (is (empty?
       (lint! "(ns foo) (defmacro deftest [name & body] `(defn ~name [] ~@body)) (deftest foo)"
              '{:linters {:unresolved-symbol {:level :warning}}
                :lint-as {foo/deftest clojure.test/deftest}})))
  (is (empty?
       (lint! (io/file "corpus" "lint_as_for.clj")
              '{:linters {:unresolved-symbol {:level :warning}}})))
  (is (empty?
       (lint! "(ns foo (:require [weird.lib :refer [weird-def]]))

(weird-def foo x y z) foo"
              '{:linters {:unresolved-symbol {:level :warning}}
                :lint-as {weird.lib/weird-def clj-kondo.lint-as/def-catch-all}})))
  (is (empty?
       (lint! "(ns foo (:require [orchestra.core :refer [defn-spec]]))

(defn- foo [])

(defn-spec my-inc integer?
  [a integer?] ; Each argument is followed by its spec.
  (foo) ;; private function is used
  (inc \"foo\") ;; type mismatch ignored
)

(my-inc)"
              '{:linters {:unresolved-symbol {:level :warning}}
                :lint-as {orchestra.core/defn-spec clj-kondo.lint-as/def-catch-all}})))

  (is (empty?
       (lint! "(ns foo (:require [rum.core :as rum]))

(rum/defcs stateful < (rum/local 0 ::key)
  [state label]
  (let [local-atom (::key state)]
    [:div { :on-click (fn [_] (swap! local-atom inc)) }
      label \": \" @local-atom]))

(stateful)
"
              '{:linters {:unresolved-symbol {:level :warning}}
                :lint-as {rum.core/defcs clj-kondo.lint-as/def-catch-all}})))
  (is (empty?
       (lint! "(ns foo
  (:require plumbing.core))

(let [live? true]
  (-> {}
      (plumbing.core/?> live? (assoc :live live?))))
" '{:lint-as {plumbing.core/?> clojure.core/cond->}})))
  (is (empty?
       (lint! "(ns repro
  {:clj-kondo/config '{:lint-as {repro/defdude clj-kondo.lint-as/def-catch-all}}})

(defmacro defdude [_ & _])

(defdude x
  x x/c)"))))

(deftest letfn-test
  (assert-submaps '({:file "<stdin>",
                     :row 1,
                     :col 11,
                     :level :error,
                     :message "clojure.core/select-keys is called with 0 args but expects 2"})
                  (lint! "(letfn [] (select-keys))"))
  (assert-submaps '({:file "<stdin>",
                     :row 1,
                     :col 19,
                     :level :error,
                     :message "f1 is called with 0 args but expects 1"})
                  (lint! "(letfn [(f1 [_])] (f1))"))
  (assert-submaps '({:file "<stdin>",
                     :row 1,
                     :col 17,
                     :level :error,
                     :message "recur argument count mismatch (expected 1, got 0)"})
                  (lint! "(letfn [(f1 [_] (recur))])"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 17,
      :level :error,
      :message "f2 is called with 0 args but expects 1"})
   (lint! "(letfn [(f1 [_] (f2)) (f2 [_])])"))
  (testing "#2386"
    (assert-submaps2
     '({:file "<stdin>", :row 13, :col 26, :level :warning, :message "Expected: number, received: keyword."})
     (lint! "(def xxx
  (letfn [(abc [a b]
            (+ a b))
          (abc2 [a b]
            (+ a b))
          (abc3 [a b]
            (+ a b))
          (abc4 [a b]
            (+ a b))
          (abc5 [a b]
            (+ a b))
          (abc6 [a b]
            (+ a b) (inc :foo)
            )]
    (abc 1 2)
    (abc2 1 2)
    (abc3 1 2)
    (abc4 1 2)
    (abc5 1 2)
    (abc6 1 2)))"
            {:linters {:type-mismatch {:level :warning}}}))))

(deftest namespace-syntax-test
  (assert-submaps '({:file "<stdin>",
                     :row 1,
                     :col 5,
                     :level :error,
                     :message "namespace name expected"})
                  (lint! "(ns \"hello\")"))
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 19, :level :error, :message "Unparsable libspec: [foo oh-no :as]"})
   (lint! "(ns foo (:require [foo oh-no :as]))" {:linters {:syntax {:level :error}}}))
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 11, :level :error, :message "Unparsable libspec: [foo oh-no :as]"})
   (lint! "(require '[foo oh-no :as])" {:linters {:syntax {:level :error}}})))

(deftest varname-syntax-test
  ;; TODO: linter is triggered twice, why?
  ;; TODO: clj-kondo/ignore doesn't work yet
  (assert-submaps2
   [{:file "<stdin>", :row 2, :col 7, :level :error, :message "Symbols starting or ending with dot (.) are reserved by Clojure: .foo"}
    {:file "<stdin>", :row 3, :col 7, :level :error, :message "Symbols starting or ending with dot (.) are reserved by Clojure: bar."}]
   (lint! "
(defn .foo [])
(defn bar. [])
(defn #_:clj-kondo/ignore .dude. [])
#_:clj-kondo/ignore (defn .dude2 [])" {:linters {:syntax {:level :error}}})))

(deftest call-as-use-test
  (is (empty?
       (lint!
        "(extend-protocol
           clojure.lang.IChunkedSeq
           (internal-reduce [s f val]
            (recur (chunk-next s) f val)))"))))

(deftest redefined-var-test
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 15,
      :level :warning,
      :message "redefined var #'user/foo"})
   (lint! "(defn foo []) (defn foo [])"))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 29,
      :level :warning,
      :message "redefined var #'user/foo"})
   (lint! "(let [bar 42] (def foo bar) (def foo bar))"))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 1,
      :level :warning,
      :message "inc already refers to #'clojure.core/inc"})
   (lint! "(defn inc [])"))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 1,
      :level :warning,
      :message "inc already refers to #'cljs.core/inc"})
   (lint! "(defn inc [])" "--lang" "cljs"))
  (assert-submaps2 '({:file "<stdin>",
                      :row 1,
                      :col 20,
                      :level :warning,
                      :message "namespace bar is required but never used"}
                     {:file "<stdin>",
                      :row 1,
                      :col 32,
                      :level :warning,
                      :message "#'bar/x is referred but never used"}
                     {:file "<stdin>",
                      :row 1,
                      :col 38,
                      :level :warning,
                      :message "x already refers to #'bar/x"})
                   (lint! "(ns foo (:require [bar :refer [x]])) (defn x [])"))
  (is (empty? (lint! "(defn foo [])")))
  (is (empty? (lint! "(ns foo (:refer-clojure :exclude [inc])) (defn inc [])")))
  (is (empty? (lint! "(declare foo) (def foo 1)")))
  (is (empty? (lint! "(def foo 1) (declare foo)" 
                     {:linters {:redundant-declare {:level :off}}})))
  (is (empty? (lint! "(if (odd? 3) (def foo 1) (def foo 2))")))
  (doseq [[desc core-src expected]
          [["defining req! missing from a cached clojure.core with map does not warn"
            "(ns clojure.core) (defn map [f coll]) (defn inc [x])"
            '({:message "inc already refers to #'clojure.core/inc"}
              {:message "in-ns already refers to #'clojure.core/in-ns"})]
           ["defining req! missing from a cached clojure.core without map warns"
            "(ns clojure.core) (defn inc [x])"
            '({:message "req! already refers to #'clojure.core/req!"}
              {:message "inc already refers to #'clojure.core/inc"}
              {:message "in-ns already refers to #'clojure.core/in-ns"})]]]
    (testing desc
      (fs/with-temp-dir [dir {}]
        (let [cache-dir (str (fs/path dir "cache"))
              core-file (fs/file dir "core.clj")]
          (spit core-file core-src)
          (lint! core-file "--cache" "true" "--cache-dir" cache-dir "--dependencies")
          (assert-submaps2
           expected
           (lint! "(defn req! []) (defn inc []) (defn in-ns [])"
                  "--cache" "true" "--cache-dir" cache-dir))))))
  (testing "defining req! missing from a clojure.core linted in the same run does not warn"
    (fs/with-temp-dir [dir {}]
      (let [core-file (fs/file dir "core.clj")
            src-file (fs/file dir "a.clj")]
        (spit core-file "(ns clojure.core) (defn map [f coll]) (defn inc [x])")
        (spit src-file "(ns a) (defn req! []) (defn inc [])")
        (assert-submaps2
         '({:message "inc already refers to #'clojure.core/inc"})
         (lint! [core-file src-file])))))
  (testing "disable linter in comment"
    (is (empty? (lint! "(comment (def x 1) (def x 2))")))
    (is (empty? (lint! "(comment (def x 1)) (def x 2)")))))

(deftest constant-condition-test
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 15,
      :level :warning,
      :message "Unreachable code"})
   (lint! "(cond :else 1 (odd? 1) 2)"
          {:linters {:constant-condition {:level :warning}}})))

(deftest dont-crash-analyzer-test
  (doseq [example ["(let)" "(if-let)" "(when-let)" "(loop)" "(doseq)"]
          :let [prog (str example " (inc)")]]
    (is (some (fn [finding]
                (submap? {:file "<stdin>",
                          :row 1,
                          :level :error,
                          :message "clojure.core/inc is called with 0 args but expects 1"}
                         finding))
              (lint! prog)))))

(deftest for-doseq-test
  (assert-submaps
   [{:col 8 :message #"vector"}]
   (lint! "(doseq 1 2)"))
  (is (empty? (lint! "(for [select-keys []] (select-keys 1))")))
  (is (empty? (lint! "(doseq [select-keys []] (select-keys 1))"))))

(deftest keyword-call-test
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 1,
      :level :error,
      :message "keyword :x is called with 3 args but expects 1 or 2"})
   (lint! "(:x 1 2 3)"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 10,
      :level :error,
      :message "keyword :b/x is called with 3 args but expects 1 or 2"})
   (lint! "(ns foo) (:b/x {:bar/x 1} 1 2)"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 33,
      :level :error,
      :message "keyword :bar/x is called with 3 args but expects 1 or 2"})
   (lint! "(ns foo (:require [bar :as b])) (::b/x {:bar/x 1} 1 2)"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 10,
      :level :error,
      :message "keyword :foo/x is called with 3 args but expects 1 or 2"})
   (lint! "(ns foo) (::x {::x 1} 2 3)"))
  (is (empty?
       (lint! "(select-keys (:more 1 2 3 4) [])" "--config"
              "{:linters {:invalid-arity {:skip-args [clojure.core/select-keys]}}}"))))

(deftest map-call-test
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 1,
      :level :error,
      :message "map is called with 0 args but expects 1 or 2"})
   (lint! "({:a 1})"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 1,
      :level :error,
      :message "map is called with 3 args but expects 1 or 2"})
   (lint! "({:a 1} 1 2 3)"))
  (is (empty? (lint! "(foo ({:a 1} 1 2 3))" "--config"
                     "{:linters {:invalid-arity {:skip-args [user/foo]}
                                 :unresolved-symbol {:level :off}}}")))
  (assert-submaps2
   '({:file "<stdin>", :row 1, :col 6, :level :error, :message "Map is called with 3 args but expects 1 or 2"})
   (lint! "(map {} [1 2 3] [1 2 3] [1 2 3])"))
  (testing "(map {}), (map #{}), (map []) and (mapcat {}) report no :invalid-arity"
    (is (empty? (lint! "(map {}) (map #{}) (map []) (mapcat {})"))))
  (assert-submaps2
   '({:file "<stdin>",
      :row 1,
      :col 19,
      :level :error,
      :message "map is called with 3 args but expects 1 or 2"})
   (lint! "(let [foo {:a 1}] (foo 1 2 3))")))

(deftest symbol-call-test
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 1,
      :level :error,
      :message "symbol is called with 0 args but expects 1 or 2"})
   (lint! "('foo)"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 1,
      :level :error,
      :message "symbol is called with 3 args but expects 1 or 2"})
   (lint! "('foo 1 2 3)"))
  (is (empty? (lint! "(foo ('foo 1 2 3))" "--config"
                     "{:linters {:invalid-arity {:skip-args [user/foo]}
                                 :unresolved-symbol {:level :off}}}"))))

(deftest vector-or-set-call-test
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 1, :level :error, :message "Vector can only be called with 1 arg but was called with: 0"}
     {:file "<stdin>", :row 1, :col 13, :level :error, :message "Vector can only be called with 1 arg but was called with: 2"})
   (lint! "([]) ([] 1) ([] 1 2)"))
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 1, :level :error, :message "Set can only be called with 1 arg but was called with: 0"}
     {:file "<stdin>", :row 1, :col 15, :level :error, :message "Set can only be called with 1 arg but was called with: 2"})
   (lint! "(#{}) (#{} 1) (#{} 1 2)"))
  (assert-submaps
    '({:file "<stdin>", :row 1, :col 1, :level :error, :message "Set can only be called with 1 or 2 args but was called with: 0"})
    (lint! "(#{}) (#{} 1) (#{} 1 2)" "--lang" "cljs"))
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 6, :level :error, :message "Set is called with 2 args but expects 1"})
   (lint! "(map #{:a 1} [1 2 3] [1 2 3])"))
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 6, :level :error, :message "Vector is called with 2 args but expects 1"})
   (lint! "(map [] [1 2 3] [1 2 3])"))
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 23, :level :error, :message "Vector can only be called with 1 arg but was called with: 2"})
   (lint! "(let [foo [:a :b :c]] (foo 1 2))")))

(deftest not-a-function-test
  (assert-submaps '({:file "<stdin>",
                     :row 1,
                     :col 2,
                     :level :error,
                     :message "a boolean is not a function"})
                  (lint! "(true 1)"))
  (assert-submaps '({:file "<stdin>",
                     :row 1,
                     :col 2,
                     :level :error,
                     :message "a string is not a function"})
                  (lint! "(\"foo\" 1)"))
  (assert-submaps '({:file "<stdin>",
                     :row 1,
                     :col 2,
                     :level :error,
                     :message "a number is not a function"})
                  (lint! "(1 1)"))
  (assert-submaps '({:file "<stdin>",
                     :row 1,
                     :col 3,
                     :level :error,
                     :message "a list is not a function"})
                  (lint! "('(foo) 1)"))
  (assert-submaps '({:file "<stdin>",
                     :row 1,
                     :col 3,
                     :level :error,
                     :message "a number is not a function"})
                  (lint! "('1 1)"))
  (assert-submaps
   [{:file "<stdin>", :row 1, :col 21, :level :error
     :message "Can't call a string as a function"}]
   (lint! "(def foo \"foo\") foo (foo 1) (defn bar [x] x) (bar foo)"
          {:linters {:type-mismatch {:level :error}}}))
  (is (empty? (lint! "'(1 1)")))
  (is (empty? (lint! "(foo (1 1))" "--config"
                     "{:linters {:not-a-function {:skip-args [user/foo]}
                                 :unresolved-symbol {:level :off}}}")))
  (is (empty? (lint! "(defrecord Foo [field]) #user.Foo{:field (\"asd\")}"
                     {:linters {:not-a-function {:level :error}}})))
  (is (empty? (lint! "('{:a 1} :a)"
                     {:linters {:not-a-function {:level :error}}}))))

(deftest cljs-self-require-test
  (is (empty? (lint! (io/file "corpus" "cljs_self_require.cljc")))))

(deftest unsupported-binding-form-test
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 12,
      :level :error,
      :message "unsupported binding form :x"})
   (lint! "(defn foo [:x])"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 12,
      :level :error,
      :message "unsupported binding form a/a"})
   (lint! "(defn foo [a/a])"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 7,
      :level :error,
      :message "unsupported binding form 1"})
   (lint! "(let [1 1])"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 7,
      :level :error,
      :message "unsupported binding form (x)"})
   (lint! "(let [(x) 1])"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 10,
      :level :error,
      :message "unsupported binding form ::as"})
   (lint! "(let [[a ::as b] [1 2]] [a b])"))
  (is (empty? (lint! "(fn [[x y z] :as x])" {:linters {:shadowed-fn-param {:level :off}}})))
  (is (empty? (lint! "(fn [[x y z & xs]])")))
  (is (empty? (lint! "(let [^String x \"foo\"])"))))

(deftest non-destructured-binding-test
  (doseq [input ["(let [{:keys [:i] :or {i 2 j 3}} {}] i)"
                 "(let [{:or {i 2 j 3} :keys [:i]} {}] i)"]]
    (assert-submaps '({:file "<stdin>",
                       :row 1
                       :level :warning,
                       :message "j is not bound in this destructuring form"})
                    (lint! input {:linters {:unused-binding {:level :warning}}}))))

(deftest show-rule-name-in-message-output-test
  (letfn [(run-main [config]
            (->> (main "--cache" "false" "--lint" "-" "--config" config)
                 (with-out-str)
                 (with-in-str "(inc)(dec)")
                 (str/split-lines)
                 ;; dropping the 'linting took' line
                 (drop-last)))]
    (testing "with :show-rule-name-in-message true"
      (doseq [output-line (run-main "{:output {:linter-name true}}")
              :let [[_ begin] (re-matches #".*(<stdin>:\d+:\d+).*" output-line)]]
        (testing (str "output line '" begin "' ")
          (is (str/ends-with? output-line "[:invalid-arity]") "has rule name"))))
    (testing "with :show-rule-name-in-message false"
      (doseq [output-line (run-main "{:output {:show-rule-name-in-message false}}")
              :let [[_ begin] (re-matches #".*(<stdin>:\d+:\d+).*" output-line)]]
        (testing (str "output line '" begin "' ")
          (is (not (str/ends-with? output-line "[:invalid-arity]")) "doesn't have rule name"))))))

(deftest defprotocol-test
  (assert-submaps
   '({:file "corpus/defprotocol.clj",
      :row 14,
      :col 1,
      :level :error,
      :message "defprotocol/-foo is called with 4 args but expects 1, 2 or 3"})
   (lint! (io/file "corpus" "defprotocol.clj")))
  (is (empty? (lint! "
(ns repro
  (:import
    [clojure.lang IReduceInit]))

(defprotocol Db
  (-list-resources ^IReduceInit [db type start-id]))")))
  (assert-submaps2
   '({:row 1,
      :col 26,
      :level :error,
      :message "Protocol methods do not support varargs."})
   (lint! "(defprotocol Foo (foo [x & xs]))"))

  (assert-submaps2
   [{:file "<stdin>",
     :row 1,
     :col 32,
     :level :warning,
     :message "Prefer a symbol to refer to the array class"}]
   (lint! "(defprotocol Foo) (extend-type (Class/forName \"[Ljava.lang.String;\") Foo)")))

(deftest defrecord-test
  (assert-submaps
   '({:file "corpus/defrecord.clj",
      :row 8,
      :col 3,
      :level :warning,
      :message "Missing protocol method(s): bar"}
     {:file "corpus/defrecord.clj",
      :row 9,
      :col 4,
      :level :warning,
      :message "Unresolved protocol method: barx"}
     {:file "corpus/defrecord.clj",
      :row 13,
      :col 23,
      :level :warning,
      :message "unused binding this"}
     {:file "corpus/defrecord.clj",
      :row 15,
      :col 1,
      :level :error,
      :message "defrecord/->Thing is called with 3 args but expects 2"}
     {:file "corpus/defrecord.clj",
      :row 16,
      :col 1,
      :level :error,
      :message "defrecord/map->Thing is called with 2 args but expects 1"})
   (lint! (io/file "corpus" "defrecord.clj")
          "--config" "{:linters {:unresolved-protocol-method {:level :warning} :unused-binding {:level :warning}}}"))
  (is (empty? (lint! (io/file "corpus" "record_protocol_metadata.clj")
                     {:unused-import {:level :warning}}))))

(deftest deftype-test
  (assert-submaps
   '({:file "corpus/deftype.cljs", :row 9, :col 10, :level :warning, :message "unused binding coll"}
     {:file "corpus/deftype.cljs", :row 17, :col 16, :level :warning, :message "unused binding coll"})
   (lint! (io/file "corpus" "deftype.cljs")
          "--config" "{:linters {:unused-binding {:level :warning}}}"))

  (assert-submaps
   [{:file "<stdin>", :row 1, :col 1, :level :error, :message "clojure.core/deftype is called with 0 args but expects 2 or more"}]
   (lint! "(deftype)")))

(deftest defmulti-test
  (assert-submaps
   '({:file "corpus/defmulti.clj",
      :row 7,
      :col 12,
      :level :error,
      :message "Unresolved symbol: greetingx"}
     {:file "corpus/defmulti.clj",
      :row 7,
      :col 35,
      :level :warning,
      :message "unused binding y"}
     {:file "corpus/defmulti.clj",
      :row 13,
      :col 24,
      :level :warning,
      :message "unused binding y"}
     {:file "corpus/defmulti.clj",
      :row 13,
      :col 39,
      :level :error,
      :message "clojure.core/inc is called with 0 args but expects 1"})
   (lint! (io/file "corpus" "defmulti.clj")
          '{:linters {:unused-binding {:level :warning}
                      :unresolved-symbol {:level :error}}}))
  (is (empty? (lint! "(defmulti foo)"))))

(deftest misc-false-positives-test
  (is (empty? (lint! "(cond-> 1 true (as-> x (inc x)))")))
  (is (empty? (lint! "(ns foo) (defn foo [] (ns bar (:require [clojure.string :as s])))")))
  (is (empty? (lint! "(defn foo [x y z] ^{:a x :b y :c z} [1 2 3])")))
  (is (empty? (lint! "(fn [^js x] x)"
                     {:linters {:unresolved-symbol {:level :error}}}
                     "--lang" "cljs")))
  (is (empty? (lint! "(= '`+ (read-string \"`+\"))"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! (io/file "corpus" "core.rrb-vector.clj")
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(ns repro (:require [clojure.string :refer [starts-with?]]))
                      (defn foo {:test-fn starts-with?} [])"
                     {:linters {:unresolved-symbol {:level :error}}})))
  ;; There actually still is issue #450 that would cause this error. But we had
  ;; special handling for constructor calls before and we don't want new errors
  ;; when PR #557 is merged.
  (is (empty? (lint! "(import my.ns.Obj) (Obj.)"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! (io/file "project.clj")
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "^{:a #js [1 2 3]} [1 2 3]"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! (io/file "corpus" "metadata.clj")
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(.log js/console ^js #js [1 2 3])"
                     {:linters {:unresolved-symbol {:level :error}}}
                     "--lang" "cljs")))
  (is (empty? (lint! "(bound-fn [x] x)"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! (io/file "corpus" "nested_syntax_quote.clj")
                     {:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "(doseq [[ns-sym _ alias-sym] (cons t ts)] (create-ns ns-sym)  (alias alias-sym ns-sym))"
                     {:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "
(ns app.repro (:import java.lang.String))
(defmacro test-macro
  []
  ;^String (str \"a\" \"b\")
  `(let [test# ^String (str \"a\" \"b\")]
     test#))"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(when-let [x 1] x x x)"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(defn foo [x] (if-let [x 1] x x))"
                     {:linters {:unused-binding {:level :warning}
                                :unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "goog.global"
                     {:linters {:unresolved-symbol {:level :error}}}
                     "--lang" "cljs")))
  (is (empty? (lint! "(fn [x] (* ^number x 1))"
                     {:linters {:unresolved-symbol {:level :error}}}
                     "--lang" "cljs")))
  (is (empty? (lint! "
(clojure.core/let ^{:row 15, :col 2, :line 1} [^{:row 15, :col 3} x 1] ^{:row 16, :col 2} (^{:row 16, :col 3} inc ^{:row 16, :col 7} x))"
                     {:linters {:type-mismatch {:level :error}}})))
  (is (empty? (lint! "(def x) (doto x)")))
  (is (empty? (lint! "(def ^:private a 1) (let [{:keys [a] :or {a a}} {}] a)"
                     {:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "(scala.Int/MinValue)" {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(require '[clojure.string :as s]) '::s/foo")))
  (is (empty? (lint! "(simple-benchmark [x 100] (+ 1 2 x) 10)"
                     {:linters {:unresolved-symbol {:level :error}}}
                     "--lang" "cljs")))
  (is (empty? (lint! "(defn foo [_a _b] (dosync (recur)))")))
  (is (empty? (lint! "(defn foo [_a _b] (lazy-seq (recur)))")))
  (is (empty? (lint! "(defn foo [_a _b] (lazy-cat (recur)))")))
  (is (empty? (lint! "(ns foo (:refer-clojure :only [defn]))")))
  (is (empty? (lint! "
(ns kitchen-async.promise
  (:refer-clojure :exclude [promise ->])
  (:require [clojure.core :as cc]))

(defmacro promise []
  (cc/let [_ (cond-> []
               true (conj 1))]))

(defmacro -> [])"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(fn [^clj x] ^clj x)"
                     {:linters {:unresolved-symbol {:level :error}}}
                     "--lang" "cljs")))
  (is (empty? (lint! "
(ns foo)

(gen-class
 :name foo.Engine
 :state state
 :init init
 :methods [[eval [java.util.HashMap String] java.util.Map]])"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "
(exists? foo.bar/baz)"
                     {:linters {:unresolved-symbol {:level :error}
                                :unresolved-namespace {:level :error}}}
                     "--lang" "cljs")))
  (is (empty? (lint! "(def ^{:macro true} foo (fn* [_ _] (map (fn* []) [])))")))
  (is (empty? (lint! "::f._al")))
  (is (empty? (lint! "(with-precision 6 :rounding CEILING (+ 3.5555555M 1))"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(aget (into-array [1 2 3]) 0 1 2)"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(declare ethers magic)
                      (new (.. ethers -providers -Web3Provider) (.-rpcProvider magic))"
                     {:linters {:unresolved-symbol {:level :error}}}
                     "--lang" "cljs")))
  (is (empty? (lint! "(def Vec 1)"
                     {:linters {:redefined-var {:level :error}}})))
  (is (empty? (lint! "(ns a.b.c)
(gen-interface
 :name a.b.c.Foo
 :methods [[bar [String] Object]])"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(#_:clj-kondo/ignore load-string 1)"
                     {:linters {:unresolved-symbol {:level :error}}}
                     "--lang" "cljs")))
  (is (empty? (lint! "(ns foo (:require [clojure.string :as string])) string/join (defprotocol IDude) (extend-type string  IDude)"
                     {:linters {:unresolved-symbol {:level :error}
                                :unresolved-var {:level :error}}}
                     "--lang" "cljs"))))

(deftest tagged-literal-test
  (is (empty?
       (lint! "(let [x 1] #js {:a x})"
              {:linters {:unused-binding {:level :warning}}}
              "--lang" "cljs")))
  (is (empty?
       (lint! "(set! *default-data-reader-fn* tagged-literal)
               #read-thing ([1 2 3] 4 5 6 (inc :foo))")))
  (is (empty?
       (lint! "(let [foo \"2022-02-10\"
                    bar #time/date foo]
                bar)"
              {:linters {:unused-binding {:level :warning}}}))))

(deftest data-readers-config-test
  (is (empty? (lint! (io/file "corpus/data_readers.clj")
                     {:linters {:unresolved-symbol {:level :error}
                                :unresolved-namespace {:level :error}}})))
  (is (empty? (lint! (io/file "corpus/data_readers.cljc")
                     {:linters {:unresolved-symbol {:level :error}
                                :unresolved-namespace {:level :error}}}))))

(deftest extend-type-specify-test
  (assert-submaps
   '({:file "<stdin>", :row 2, :col 25, :level :error, :message "Unresolved symbol: x"})
   (lint! "
(specify! #js {:current x}
  IDeref
  (-deref [this]
    (.-current ^js this)))"
          {:linters {:unresolved-symbol {:level :error}}}
          "--lang" "cljs"))
  (is (empty?
       (lint! "
(extend-type String
  clojure.lang.IDeref
  (deref [this]
    this))"
              {:linters {:unresolved-symbol {:level :error}}}))))

(deftest js-property-access-test
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 1, :level :error, :message "Unresolved symbol: foo"})
   (lint! "foo.bar"
          {:linters {:unresolved-symbol {:level :error}}}
          "--lang" "cljs"))
  (is (empty? (lint! "(let [foo #js{}] foo.bar (foo.bar)) (def bar #js {}) bar.baz (bar.baz)"
                     {:linters {:unresolved-symbol {:level :error}}}
                     "--lang" "cljs"))))

(deftest amap-test
  (is (empty? (lint! "
(def an-array (int-array 25000 (int 0)))

(amap ^ints an-array idx ret
      (+ (int 1)
         (aget ^ints an-array idx)))"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "(let [nodes (into-array [1 2 3]) nodes (amap nodes idx _ idx)] nodes)"
                     {:linters {:unused-binding {:level :warning}
                                :unresolved-symbol {:level :error}}}))))

(deftest proxy-super-test
  (is (empty? (lint! "
(proxy [java.util.ArrayList] []
  (add [x]
    (let [^ArrayList this this] (proxy-super add x))))
" {:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! "
(proxy [java.util.ArrayList] []
  (add [x] (let [xx x] (proxy-super add xx))))"
                     {:linters {:unused-binding {:level :warning}
                                :unresolved-symbol {:level :error}}}))))

(deftest proxy-test
  (testing "proxy method bodies are linted with params and this bound"
    (assert-submaps2
     '({:row 1 :col 38 :message "clojure.core/inc is called with 2 args but expects 1"}
       {:row 1 :col 48 :message "Unresolved symbol: y"}
       {:row 1 :col 66 :message "unused binding x"})
     (lint! "(proxy [Object] [] (toString [] (str (inc 1 2) y this)) (equals [x] true))"
            {:linters {:unused-binding {:level :warning}
                       :unresolved-symbol {:level :error}}}))))

(deftest with-redefs-test
  (assert-submaps '({:file "<stdin>", :row 1, :col 14,
                     :level :error, :message "with-redefs requires a vector for its binding"})
                  (lint! "(with-redefs 1)"))
  (assert-submaps '({:file "<stdin>", :row 1, :col 14,
                     :level :error, :message "with-redefs binding vector requires even number of forms"})
                  (lint! "(with-redefs [clojure.core/inc])"))
  (is (empty? (lint! "
(ns foo) (defn- private-fn []) (private-fn)
(ns bar (:require [foo]))
(with-redefs [foo/private-fn (fn [])]
  (+ 1 2 3))")))
  (is (empty? (lint! (io/file "corpus" "with_redefs.clj"))))
  (testing "binding is linted the same way as with-redefs"
    (is (empty? (lint! "(ns foo) (def ^:private ^:dynamic *foo*) *foo* (ns bar (:require [foo])) (binding [foo/*foo* 2])")))))

(deftest file-error-test
  (assert-submaps '({:file "not-existing.clj",
                     :row 0,
                     :col 0,
                     :level :error,
                     :message "file does not exist"})
                  (lint! (io/file "not-existing.clj"))))

(deftest edn-test
  (assert-submaps
   '({:file "corpus/edn/edn.edn",
      :row 1,
      :col 10,
      :level :error,
      :message "duplicate key a"})
   (lint! (io/file "corpus" "edn"))))

(deftest spec-test
  (assert-submaps
   [{:file "corpus/spec_syntax.clj",
     :row 9,
     :col 9,
     :level :error,
     :message "expected symbol"}
    {:file "corpus/spec_syntax.clj",
     :row 9,
     :col 11,
     :level :error,
     :message "missing value for key :args"}
    {:file "corpus/spec_syntax.clj",
     :row 11,
     :col 13,
     :level :error,
     :message "unknown option :xargs"}
    #_{:file "corpus/spec_syntax.clj",
       :row 20,
       :col 9,
       :level :error,
       :message "Unresolved symbol: xstr/starts-with?"}
    {:file "corpus/spec_syntax.clj",
     :row 31,
     :col 15,
     :level :error,
     :message "unknown option ::opt"}
    {:file "corpus/spec_syntax.clj",
     :row 32,
     :col 15,
     :level :error,
     :message "unknown option ::opt-un"}
    {:file "corpus/spec_syntax.clj",
     :row 33,
     :col 15,
     :level :error,
     :message "unknown option ::req"}
    {:file "corpus/spec_syntax.clj",
     :row 34,
     :col 15,
     :level :error,
     :message "unknown option ::req-un"}
    {:file "corpus/spec_syntax.clj",
     :row 35,
     :col 15,
     :level :error,
     :message "unknown option ::gen"}]
   (lint! (io/file "corpus" "spec_syntax.clj")
          '{:linters {:unresolved-symbol {:level :error}
                      :unused-namespace {:level :error}}})))

(deftest hashbang-test
  (assert-submaps
   '({:file "<stdin>",
      :row 2,
      :col 1,
      :level :error,
      :message "clojure.core/inc is called with 0 args but expects 1"})
   (lint! "#!/usr/bin/env clojure\n(inc)")))

(deftest GH-301-test
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 15,
      :level :error,
      :message "duplicate key :&::before"})
   (lint! "{:&::before 1 :&::before 1}")))

(deftest misplaced-docstring-test
  (doseq [lang ["clj" "cljs"]]
    (testing
     (str "misplaced docstring: " lang)
      (assert-submaps
       '({:file "<stdin>",
          :row 1,
          :col 13,
          :level :warning,
          :message "Misplaced docstring."})
       (lint! "(defn f [x] \"dude\" x)"
              {:linters {:redundant-expression {:level :off}}}
              "--lang" lang))))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 17,
      :level :warning,
      :message "Misplaced docstring."})
   (lint! "(defn foo [x y] \"dude

          \" [x y])"
          {:linters {:redundant-expression {:level :off}}}))
  (is (empty? (lint! "(defn f [x] \"dude\")")))
  (is (empty? (lint! "(require '[clojure.test :as test])
                      (test/deftest foo-test \"this-aint-a-docstring\" (test/is (= 4 5)))")))
  ;; for now this is empty, but in the next version we might warn about the
  ;; string "dude" being a discarded value
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 20, :level :warning, :message "Unused value: \"dude\""})
   (lint! "(defn f \"dude\" [x] \"dude\" x)" {:linters {:unused-value {:level :warning}}})))

(deftest defn-syntax-test
  (assert-submaps '({:file "<stdin>",
                     :row 1,
                     :col 1,
                     :level :error,
                     :message "Invalid function body."})
                  (lint! "(defn f \"dude\" x) (f 1)"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 12,
      :level :error,
      :message "Invalid function body."})
   (lint! "(defn oops ())"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 12,
      :level :error,
      :message "Function arguments should be wrapped in vector."})
   (lint! "(defn oops (x))"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 22,
      :level :error,
      :message "More than one function overload with arity 2."})
   (lint! "(defn fun ([x y] x) ([y x] y))"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 14,
      :level :error,
      :message "More than one function overload with arity 1."})
   (lint! "(fn ([x] x) ([y] y))"))
  (is (empty? (lint! "(defn ok-fine [] {:this :is :not :attr-map2 :meta :data})")))
  (testing "multi-arity"
    (is (empty? (lint! "(defn- second-attr-map-private-defn ([]) {:look :metadata!})
                      (second-attr-map-private-defn)")))
    (is (empty? (lint! "(defn second-attr-map ([]) ([x] x) {:look :metadata!})")))
    (is (empty? (lint! "(defmacro ^{:leading :meta} second-attr-map-macro {:attr1 :meta} ([]) ([x] x) {:attr2 :metadata!})")))
    (is (empty? (lint! "(let [[x y & xs :as ys] foo] [x y xs ys])")))
    (assert-submaps
     '({:file "<stdin>"
        :row 1
        :col 27
        :level :error
        :message "Function arguments should be wrapped in vector."})
     (lint! "(defn oopsie ([]) ([x] x) [:not :good])"))
    (assert-submaps
     '({:file "<stdin>"
        :row 1
        :col 19
        :level :error
        :message "Function arguments should be wrapped in vector."})
     (lint! "(defn oopsie ([]) {:not :good} {:look metadata!})"))
    (assert-submaps
     '({:file "<stdin>"
        :row 1
        :col 19
        :level :error
        :message "Function arguments should be wrapped in vector."})
     (lint! "(defn oopsie ([]) ({:not :good}))"))
    (assert-submaps2
     '({:file "<stdin>"
        :row 1
        :col 21
        :level :error
        :message "Only one varargs binding allowed but got: xs, ys"})
     (lint! "(defn foo [x y & xs ys] [x y xs ys])"))
    (assert-submaps2
     '({:file "<stdin>"
        :row 1
        :col 17
        :level :error
        :message "Only one varargs binding allowed but got: xs, ys"})
     (lint! "(let [[x y & xs ys] foo] [x y xs ys])"))
    (assert-submaps2
     '({:file "<stdin>"
        :row 1
        :col 23
        :level :error
        :message "Only one varargs binding allowed but got: c, d"})
     (lint! "(defn foo [a & [b & c d]] [a b c d])"))
    (assert-submaps2
     '({:file "<stdin>"
        :row 1
        :col 16
        :level :error
        :message "Trailing & in binding form"})
     (lint! "(defn foo [a b &] (* a b))"))
    (assert-submaps2
     '({:file "<stdin>"
        :row 1
        :col 11
        :level :error
        :message "Invalid binding: &"})
     (lint! "(let [a b & c] [a b c])"))
    (assert-submaps2
     '({:file "<stdin>"
        :row 1
        :col 22
        :level :error
        :message "Invalid binding: &"})
     (lint! "(for [x xs :let [a b & c]] [x a b c])"))
    (assert-submaps2
     '({:file "<stdin>"
        :row 1
        :col 25
        :level :error
        :message "Only one :as binding allowed but got: x, y"})
     (lint! "(defn foo [a & xs :as x y] [a xs x y])"))
    (assert-submaps2
     '({:file "<stdin>"
        :row 1
        :col 19
        :level :error
        :message "Only one varargs binding allowed but got: xs, ys"})
     (lint! "(defn foo [a & xs ys :as x y] [a xs ys x y])"))
    (assert-submaps2
     '({:file "<stdin>"
        :row 1
        :col 19
        :level :error
        :message "Trailing :as in binding form"})
     (lint! "(defn foo [a & xs :as] [a xs])"))
    (assert-submaps2
     '({:file "<stdin>"
        :row 1
        :col 21
        :level :error
        :message "Only one :as binding allowed but got: bs, &, xs"})
     (lint! "(defn foo [a :as bs & xs] [a bs xs])"))
    (is (empty? (lint! "(let [[:as xs] ys] [xs])")))))

(deftest not-empty?-test
  (let [config {:linters {:not-empty? {:level :warning}
                          :type-mismatch {:level :warning}}}]
    (assert-submaps
     []
     (lint! "(not (empty? [1]))" config))
    (assert-submaps
     [{:file "<stdin>", :row 1, :col 6, :level :warning, :message "Use (seq x) instead of (not (empty? x)) when x is a seq"}]
     (lint! "(not (empty? (map inc [])))" config))))

(deftest deprecated-var-test
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 28,
      :level :warning,
      :message "#'user/foo is deprecated"})
   (lint! "(defn ^:deprecated foo []) (foo)"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 35,
      :level :warning,
      :message "#'user/foo is deprecated since 1.0"})
   (lint! "(defn foo {:deprecated \"1.0\"} []) (foo)"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 1,
      :level :warning,
      :message "#'clojure.core/agent-errors is deprecated since 1.2"})
   (lint! "(agent-errors 1)"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 32,
      :level :warning,
      :message "#'user/foo is deprecated"})
   (lint! "(def ^:deprecated foo (fn [])) (foo)"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 32,
      :level :warning,
      :message "#'user/foo is deprecated"})
   (lint! "(def ^:deprecated foo (fn [])) foo"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 1,
      :level :warning,
      :message "#'clojure.core/replicate is deprecated since 1.3"})
   (lint! "replicate"))
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 83, :level :warning, :message "#'user/deprecated-multi is deprecated"})
   (lint! "(defmulti deprecated-multi \"Docstring\" {:private true :deprecated true} identity) (deprecated-multi)"))
  (testing "config"
    (assert-submaps
     '({:file "corpus/deprecated_var.clj", :row 9, :col 30, :level :warning, :message "#'foo.foo/deprecated-fn is deprecated"}
       {:file "corpus/deprecated_var.clj", :row 10, :col 1, :level :warning, :message "#'foo.foo/deprecated-fn is deprecated"})
     (lint! (io/file "corpus" "deprecated_var.clj")
            '{:linters
              {:deprecated-var
               {:exclude {foo.foo/deprecated-fn
                          {:namespaces [foo.bar "bar\\.*"]
                           :defs [foo.baz/allowed "foo\\.baz/ign\\.*"]}}}}})))
  (assert-submaps
   '({:file "<stdin>", :row 2, :col 40, :level :warning,
      :message "#'user/my-deprecated-var is deprecated since deprecation message"})
   (lint! "(def ^#?(:clj {:deprecated \"deprecation message\"} :cljs {})
               my-deprecated-var :bla) my-deprecated-var"
          "--lang" "cljc"))
  (is (empty? (lint! "(defn ^:deprecated foo [] (foo))")))
  (is (empty? (lint! "(def ^:deprecated foo (fn [] (foo)))")))
  (is (empty? (lint! "(ns dude {:clj-kondo/config '{:linters {:deprecated-var
                                                              {:level :off}}}})
(def ^:deprecated foo)
foo")))
  (is (empty? (lint! "(ns dude {:clj-kondo/config '{:linters {:deprecated-var
                                                              {:level :off}}}})
(def ^:deprecated foo)
foo")))
  (is (empty? (lint! "(ns dude {:clj-kondo/config '{:linters {:deprecated-var
                                                     {:exclude {dude/foo {:namespaces [dude]}}}}}})
(def ^:deprecated foo)
foo"))))

(deftest deprecated-namespace-test
  (assert-submaps '({:file "<stdin>", :row 1, :col 58, :level :warning, :message "Namespace foo is deprecated."})
                  (lint! "(ns foo {:deprecated true}) (def x 1) (ns bar (:require [foo]))"))
  (is (empty?
       (lint! "(ns foo {:deprecated true}) (def x 1) (ns bar (:require [foo]))"
              '{:linters {:deprecated-namespace {:exclude [foo]}}})))
  (assert-submaps
   [{:file "corpus/deprecated_namespace/bar.clj", :row 2, :col 13, :level :warning, :message "Namespace deprecated-namespace.foo is deprecated."}]
   (lint! (io/file "corpus/deprecated_namespace")
          '{:linters {:deprecated-namespace {:exclude [foo]}}})))

(deftest unused-referred-var-test
  (assert-submaps
   '({:file "corpus/unused_referred_var.clj",
      :row 2,
      :col 50,
      :level :warning,
      :message "#'clojure.string/ends-with? is referred but never used"})
   (lint! (io/file "corpus" "unused_referred_var.clj")))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 20,
      :level :warning,
      :message "namespace bar is required but never used"})
   (lint! "(ns foo (:require [bar :refer [bar]]))"
          '{:linters {:unused-referred-var {:exclude {bar [bar]}}}}))
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 23, :level :warning, :message "namespace aws-sdk is required but never used"}
     {:file "<stdin>", :row 1, :col 42, :level :warning, :message "#'aws-sdk/AWS is referred but never used"})
   (lint! "(ns lambda (:require [\"aws-sdk\" :default AWS]))" "--lang" "cljs"))
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 36, :level :warning, :message "#'bar/v1 is referred but never used"})
   (lint! "(ns foo (:require [bar :rename {v1 v2}])) ::bar/x"))
  (is (empty? (lint! "(ns foo (:require [bar :refer [bar]]))
        (apply bar 1 2 [3 4])")))
  (is (empty? (lint! "(ns ^{:clj-kondo/config
                            '{:linters {:unused-referred-var {:exclude {bar [bar]}}}}}
                          foo (:require [bar :refer [bar] :as b]))
        (apply b/x 1 2 [3 4])")))
  (is (empty? (lint! "(ns foo) (comment (require '[a :refer [shouldnt-warn]]) a/a)"
                     {:config-in-comment {:linters {:unused-referred-var {:level :off}}}})))
  (testing "no map in config doesn't result in exception"
    (binding [*err* (java.io.StringWriter.)]
      (is (lint! "(ns dude (:require [clojure.set :refer [union]]))"
                 '{:linters {:unused-referred-var {:exclude [clojure.set]}}}))
      (when-not tu/native?
        (is (str/includes? (str *err*) "WARNING"))))))

(deftest duplicate-require-test
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 43,
      :level :warning,
      :message "duplicate require of clojure.string"})
   (lint! "(ns foo (:require [clojure.string :as s] [clojure.string :as str])) s/join"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 54,
      :level :warning,
      :message "duplicate require of clojure.string"})
   (lint! "(ns foo (:require [clojure.string :as s])) (require 'clojure.string) s/join"))
  (assert-submaps
   []
   (lint! "(ns foo (:require [clojure.string :as s])) (require 'clojure.string :reload) s/join"))
  (is (empty? (lint! "(ns foo (:require-macros [cljs.core :as core])
                              (:require [cljs.core :as core])) core/conj"
                     "--lang" "cljs"))))

(deftest refer-all-test
  (assert-submaps
   '({:file "corpus/compojure/consumer.clj",
      :row 6,
      :col 1,
      :level :error,
      :message
      "compojure.core/defroutes is called with 0 args but expects 1 or more"}
     {:file "corpus/compojure/consumer.clj",
      :row 7,
      :col 1,
      :level :error,
      :message "compojure.core/GET is called with 0 args but expects 2 or more"}
     {:file "corpus/compojure/consumer.clj",
      :row 8,
      :col 1,
      :level :error,
      :message "compojure.core/POST is called with 0 args but expects 2 or more"}
     {:file "corpus/compojure/consumer.clj",
      :row 14,
      :col 8,
      :level :error,
      :message "Unresolved symbol: x"})
   (lint! (io/file "corpus" "compojure")
          {:linters {:unresolved-symbol {:level :error}}}))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 31,
      :level :warning,
      :message "use alias or :refer"})
   (lint! "(ns foo (:require [bar :refer :all]))"
          {:linters {:refer-all {:level :warning}}}))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 42,
      :level :warning,
      :message "use alias or :refer [capitalize join]"})
   (lint! "(ns foo (:require [clojure.string :refer :all]))
           (defn foo [strs] (join (map capitalize strs)))"
          {:linters {:refer-all {:level :warning}}}))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 48,
      :level :warning,
      :message "use alias or :refer [capitalize]"}
     {:file "<stdin>"
      :row 2
      :col 29
      :level :info
      :message "Var join is referred but used via alias: s"})
   (lint! "(ns foo (:require [clojure.string :as s :refer :all]))
           (defn foo [strs] (s/join (map capitalize strs)))"
          {:linters {:refer-all {:level :warning}}}))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 49,
      :level :warning,
      :message "Duplicate require option: :refer. Only the last value will be used."}
     {:file "<stdin>",
      :row 1,
      :col 56,
      :level :warning,
      :message "use alias or :refer [capitalize join]"})
   (lint! "(ns foo (:require [clojure.string :refer [join] :refer :all]))
           (defn foo [strs] (join (map capitalize strs)))"
          {:linters {:refer-all {:level :warning}}}))
  (assert-submaps
   '({:file "corpus/use.clj",
      :row 4,
      :col 4,
      :level :warning,
      :message "use :require with alias or :refer [join]"}
     {:file "corpus/use.clj",
      :row 9,
      :col 4,
      :level :warning,
      :message "use :require with alias or :refer [join]"}
     {:file "corpus/use.clj",
      :row 14,
      :col 4,
      :level :warning,
      :message "use :require with alias or :refer [join]"}
     {:file "corpus/use.clj",
      :row 19,
      :col 4,
      :level :warning,
      :message "use :require with alias or :refer [join]"}
     {:file "corpus/use.clj",
      :row 19,
      :col 10,
      :level :warning,
      :message "namespace clojure.string is required but never used"}
     {:file "corpus/use.clj",
      :row 19,
      :col 32,
      :level :warning,
      :message "#'clojure.string/join is referred but never used"}
     {:file "corpus/use.clj",
      :row 22,
      :col 2,
      :level :warning,
      :message "use require with alias or :refer [join]"}
     {:file "corpus/use.clj",
      :row 22,
      :col 8,
      :level :warning,
      :message "namespace clojure.string is required but never used"}
     {:file "corpus/use.clj",
      :row 22,
      :col 30,
      :level :warning,
      :message "#'clojure.string/join is referred but never used"}
     {:file "corpus/use.clj",
      :row 25,
      :col 2,
      :level :warning,
      :message "use require with alias or :refer [join]"}
     {:file "corpus/use.clj",
      :row 29,
      :col 2,
      :level :warning,
      :message "use require with alias or :refer [join]"})
   (lint! (io/file "corpus" "use.clj")
          {:linters {:refer-all {:level :warning}
                     :use {:level :warning}}}))
  (is (empty? (lint! "(require '[clojure.test :refer :all])"
                     '{:linters {:refer-all {:level :warning :exclude [clojure.test]}}})))
  (testing "vars from linted or built-in namespaces are known with :refer :all, see #1010"
    (is (empty? (lint! "
(ns deftest-resolve-test-name-fail
  (:require [clojure.string :refer :all]
            [clojure.test :refer :all]))

(deftest my-test (is (blank? \"\")))
"
                       '{:linters {:refer-all {:level :off}
                                   :unresolved-symbol {:level :error}}}))))
  (assert-submaps '[{:end-row 3, :refers [deftest is], :type :refer-all, :level :warning, :filename "<stdin>", :col 34, :end-col 38,
                     :message "use alias or :refer [deftest is]", :row 3}] (:findings (with-in-str "
(ns deftest-resolve-test
  (:require [clojure.test :refer :all]))

(deftest my-test (is (= 1 2)))
" (clj-kondo/run! {:lint ["-"]})))))

(deftest canonical-paths-test
  (testing "single file"
    (let [f (io/file
             (first (map :file (lint! (io/file "corpus" "use.clj")
                                      {:output {:canonical-paths true}}))))]
      (is (= (.getPath f) (.getAbsolutePath f)))))
  (testing "directory"
    (let [f (io/file
             (first (map :file (lint! (io/file "corpus" "private")
                                      {:output {:canonical-paths true}}))))]
      (is (= (.getPath f) (.getAbsolutePath f)))))
  (testing "jar file"
    (let [f (io/file
             (first (map :file (lint! (io/file (System/getProperty "user.home")
                                               ".m2" "repository" "org"
                                               ".." "org" ;; note: not canonical
                                               "clojure" "spec.alpha" "0.2.176"
                                               "spec.alpha-0.2.176.jar")
                                      {:output {:canonical-paths true}}))))]
      (is (= (.getPath f) (.getAbsolutePath f))))))

(deftest import-vars-test
  (assert-submaps
   '({:file "corpus/import_vars.clj",
      :row 45,
      :col 1,
      :level :error,
      :message "clojure.walk/prewalk is called with 0 args but expects 2"}
     {:file "corpus/import_vars.clj",
      :row 46,
      :col 1,
      :level :error,
      :message "app.core/foo is called with 0 args but expects 1"}
     {:file "corpus/import_vars.clj",
      :row 47,
      :col 1,
      :level :error,
      :message "clojure.walk/prewalk is called with 0 args but expects 2"}
     {:file "corpus/import_vars.clj",
      :row 48,
      :col 1,
      :level :error,
      :message "app.core/foo is called with 0 args but expects 1"}
     {:file "corpus/import_vars.clj",
      :row 49,
      :col 1,
      :level :error,
      :message "app.core/foo is called with 0 args but expects 1"})
   (lint! (io/file "corpus" "import_vars.clj")
          {:linters {:unresolved-symbol {:level :error}}}))
  (testing "import-vars with :refer syntax works"
    (is (empty? (lint! "
(ns app.core) (defn foo [_x])
(ns app.api (:require [app.core] [potemkin :refer [import-vars]]))
(import-vars [app.core :refer [foo]])
(ns consumer (:require [app.api]))
(app.api/foo 1)"
                       {:linters {:unresolved-symbol {:level :error}}}))))
  (testing "import-vars with :refer :rename syntax works"
    (assert-submaps
     '({:file "<stdin>",
        :row 5,
        :col 1,
        :level :error,
        :message "app.core/foo is called with 0 args but expects 1"})
     (lint! "
(ns app.core) (defn foo [_x])
(ns app.api (:require [app.core] [potemkin :refer [import-vars]]))
(import-vars [app.core :refer [foo] :rename {foo my-foo}])
(my-foo)"
            {:linters {:unresolved-symbol {:level :error}}}))
    (is (empty? (lint! "
(ns app.core) (defn foo [_x])
(ns app.api (:require [app.core] [potemkin :refer [import-vars]]))
(import-vars [app.core :refer [foo] :rename {foo my-foo}])
(ns consumer (:require [app.api]))
(app.api/my-foo 1)"
                       {:linters {:unresolved-symbol {:level :error}}}))))
  (testing "import-vars with :refer syntax works when using cache"
    (when (.exists (io/file ".clj-kondo"))
      (rename-path ".clj-kondo" ".clj-kondo.bak"))
    (make-dirs ".clj-kondo")
    (lint! "(ns app.core) (defn foo [])" "--cache")
    (lint! "(ns app.api (:require [potemkin :refer [import-vars]]))
            (import-vars [app.core :refer [foo]])"
           "--cache")
    (assert-submaps '({:file "<stdin>",
                       :row 1,
                       :col 49,
                       :level :error,
                       :message "app.core/foo is called with 1 arg but expects 0"})
                    (lint! "(ns consumer (:require [app.api :refer [foo]])) (foo 1)" "--cache"))
    (remove-dir ".clj-kondo")
    (when (.exists (io/file ".clj-kondo.bak"))
      (rename-path ".clj-kondo.bak" ".clj-kondo")))
  (testing "import-vars with vector works when using cache"
    (when (.exists (io/file ".clj-kondo"))
      (rename-path ".clj-kondo" ".clj-kondo.bak"))
    (make-dirs ".clj-kondo")
    (lint! "(ns app.core) (defn foo [])" "--cache")
    (lint! "(ns app.api (:require [potemkin :refer [import-vars]]))
            (import-vars [app.core foo])"
           "--cache")
    (assert-submaps '({:file "<stdin>",
                       :row 1,
                       :col 49,
                       :level :error,
                       :message "app.core/foo is called with 1 arg but expects 0"})
                    (lint! "(ns consumer (:require [app.api :refer [foo]])) (foo 1)" "--cache"))
    (remove-dir ".clj-kondo")
    (when (.exists (io/file ".clj-kondo.bak"))
      (rename-path ".clj-kondo.bak" ".clj-kondo")))
  (testing "import-vars with full qualified symbol with vector works when using cache"
    (when (.exists (io/file ".clj-kondo"))
      (rename-path ".clj-kondo" ".clj-kondo.bak"))
    (make-dirs ".clj-kondo")
    (lint! "(ns app.core) (defn foo []) (defn bar [])" "--cache")
    (lint! "(ns app.api (:require [potemkin :refer [import-vars]]))
            (import-vars app.core/foo app.core/bar)"
           "--cache")
    (assert-submaps '({:file "<stdin>",
                       :row 1,
                       :col 53,
                       :level :error,
                       :message "app.core/foo is called with 1 arg but expects 0"}
                      {:file "<stdin>",
                       :row 1,
                       :col 61,
                       :level :error,
                       :message "app.core/bar is called with 1 arg but expects 0"})
                    (lint! "(ns consumer (:require [app.api :refer [foo bar]])) (foo 1) (bar 2)" "--cache"))
    (remove-dir ".clj-kondo")
    (when (.exists (io/file ".clj-kondo.bak"))
      (rename-path ".clj-kondo.bak" ".clj-kondo")))
  (testing "aliases"
    (assert-submaps
     '({:file "<stdin>", :row 9, :col 10, :level :error, :message "clojure.string/starts-with? is called with 0 args but expects 2"}
       {:file "<stdin>", :row 9, :col 27, :level :error, :message "Unresolved var: i/x"})
     (lint! "
(ns importing-ns
  (:require [potemkin :refer [import-vars]]
            [clojure.string :as str]))

(import-vars [str blank?, starts-with?])

(ns using-ns (:require [importing-ns :as i]))
i/blank? (i/starts-with?) i/x
"
            {:linters {:invalid-arity {:level :error}
                       :unresolved-symbol {:level :error}
                       :unresolved-var {:level :error}
                       :type-mismatch {:level :error}}})))
  (is (empty? (lint! "
(ns dev.clj-kondo {:clj-kondo/config '{:linters {:missing-docstring {:level :warning}}}}
(:require [potemkin :refer [import-vars]]
          [clojure.string]))

(import-vars [clojure.string blank?, starts-with?, ends-with?, includes?])"
                     {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty? (lint! "
(ns foo.bar)

(defn foo []) ;; non-empty to generated ns cache

;; dynamically generated baz

(ns foo (:require [foo.bar] [potemkin :refer [import-vars]]))

(import-vars [foo.bar baz])

(ns bar (:require [foo]))
foo/baz
"
                     {:linters {:unresolved-symbol {:level :error}
                                :unresolved-var {:level :error}}})))
  ;; TODO? for now just include duplicate lint-as
  #_(testing "lint-as works automatically with imported vars"
      (is (empty? (lint! "
(ns foo.bar)

(defmacro defsomething [name & body])

(ns foo (:require [potemkin :refer [import-vars]]))

(import-vars [foo.bar defsomething])

(ns consumer (:require foo))
(foo/defsomething dude)
"
                         '{:lint-as {foo.bar/defsomething clojure.core/def}
                           :linters {:unresolved-symbol {:level :error}
                                     :unresolved-var {:level :error}}})))))

(deftest potemkin-import-vars-cyclic-test
  (assert-submaps
   '({:file "<stdin>", :row 4, :col 1, :level :warning, :message "redefined var #'foo/foo"})
   (lint! "
(ns foo (:require [potemkin]))
(defn foo [])
(potemkin/import-vars [foo foo])
"))
  (is (empty? (lint! "
(ns foo (:require [bar])) (require '[potemkin]) (potemkin/import-vars [bar x])
(ns bar (:require [foo] [potemkin])) (potemkin/import-vars [foo x])"))))

(deftest import-fn-test
  (testing "import-fn checks arity"
    (assert-submaps
     '({:file "<stdin>",
        :row 6,
        :col 1,
        :level :error,
        :message "app.core/foo is called with 0 args but expects 1"})
     (lint! "
(ns app.core) (defn foo [_x])
(ns app.api (:require [app.core] [potemkin :refer [import-fn]]))
(import-fn app.core/foo)
(ns consumer (:require [app.api]))
(app.api/foo)
(app.api/foo 1)"
            {:linters {:unresolved-symbol {:level :error}}})))
  (testing "import-fn with rename"
    (assert-submaps
     '({:file "<stdin>",
        :row 6,
        :col 1,
        :level :error,
        :message "app.core/foo is called with 0 args but expects 1"})
     (lint! "
(ns app.core) (defn foo [_x])
(ns app.api (:require [app.core] [potemkin :refer [import-fn]]))
(import-fn app.core/foo my-foo)
(ns consumer (:require [app.api]))
(app.api/my-foo)
(app.api/my-foo 1)"
            {:linters {:unresolved-symbol {:level :error}}})))
  (testing "import-macro works"
    (is (empty? (lint! "
(ns app.core) (defmacro my-macro [_body])
(ns app.api (:require [app.core] [potemkin :refer [import-macro]]))
(import-macro app.core/my-macro)
(ns consumer (:require [app.api]))
(app.api/my-macro 1)"
                       {:linters {:unresolved-symbol {:level :error}}}))))
  (testing "import-def works"
    (is (empty? (lint! "
(ns app.core) (def my-var 42)
(ns app.api (:require [app.core] [potemkin :refer [import-def]]))
(import-def app.core/my-var)
(ns consumer (:require [app.api]))
app.api/my-var"
                       {:linters {:unresolved-symbol {:level :error}
                                  :unresolved-var {:level :error}}}))))
  (testing "import-fn with cache"
    (when (.exists (io/file ".clj-kondo"))
      (rename-path ".clj-kondo" ".clj-kondo.bak"))
    (make-dirs ".clj-kondo")
    (lint! "(ns app.core) (defn foo [_x])" "--cache")
    (lint! "(ns app.api (:require [potemkin :refer [import-fn]]))
            (import-fn app.core/foo)"
           "--cache")
    (assert-submaps '({:file "<stdin>",
                       :row 1,
                       :col 49,
                       :level :error,
                       :message "app.core/foo is called with 0 args but expects 1"})
                    (lint! "(ns consumer (:require [app.api :refer [foo]])) (foo)" "--cache"))
    (remove-dir ".clj-kondo")
    (when (.exists (io/file ".clj-kondo.bak"))
      (rename-path ".clj-kondo.bak" ".clj-kondo"))))

(deftest dir-with-source-extension-test
  (testing "analyses source in dir with source extension"
    (let [dir (io/file "corpus" "directory.clj")
          jar (io/file "corpus" "withcljdir.jar")]
      (assert-submaps '({:file "dirinjar.clj/arity.clj" ,
                         :row 1,
                         :col 1,
                         :level :error,
                         :message "clojure.core/map is called with 0 args but expects 1, 2, 3, 4 or more"})
                      (lint! jar))
      (assert-submaps '({:file "corpus/directory.clj/arity2.clj",
                         :row 1,
                         :col 1,
                         :level :error,
                         :message "clojure.core/inc is called with 0 args but expects 1"})
                      (lint! dir)))))

(deftest core-async-alt-test
  (assert-submaps
   '({:file "corpus/core_async/alt.clj",
      :row 7,
      :col 9,
      :level :error,
      :message "Unresolved symbol: x1"}
     {:file "corpus/core_async/alt.clj",
      :row 7,
      :col 12,
      :level :error,
      :message "Unresolved symbol: x2"}
     {:file "corpus/core_async/alt.clj",
      :row 11,
      :col 24,
      :level :error,
      :message "clojure.string/join is called with 3 args but expects 1 or 2"}
     {:file "corpus/core_async/alt.clj",
      :row 12,
      :col 10,
      :level :error,
      :message "Unresolved symbol: x3"}
     {:file "corpus/core_async/alt.clj",
      :row 12,
      :col 13,
      :level :error,
      :message "Unresolved symbol: x4"})
   (lint! (io/file "corpus" "core_async" "alt.clj")
          {:linters {:unresolved-symbol {:level :error}}})))

(deftest if-test
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 1,
      :level :error,
      :message "Too few arguments to if."}
     {:file "<stdin>",
      :row 1,
      :col 6,
      :level :warning,
      :message "Missing else branch."}
     {:file "<stdin>",
      :row 1,
      :col 15,
      :level :error,
      :message "Too many arguments to if."})
   (lint! "(if) (if 1 1) (if 1 1 1 1)")))

(deftest if-not-test
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 1,
      :level :error,
      :message "clojure.core/if-not is called with 0 args but expects 2 or 3"}
     {:file "<stdin>",
      :row 1,
      :col 10,
      :level :error,
      :message "clojure.core/if-not is called with 4 args but expects 2 or 3"})
   (lint! "(if-not) (if-not 1 1 1 1)"))

  (doseq [lang ["clj" "cljs"]]
    (assert-submaps
     '({:file "<stdin>",
        :row 1,
        :col 1,
        :level :warning,
        :message "Missing else branch."})
     (lint! "(if-not 1 1)" "--lang" lang))))

(deftest unused-private-var-test
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 25,
      :level :warning,
      :message "Unused private var foo/f"})
   (lint! "(ns foo) (def ^:private f)"))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 17,
      :level :warning,
      :message "Unused private var foo/f"})
   (lint! "(ns foo) (defn- f [])"))
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 103, :level :warning, :message "Unused private var foo/g"})
   (lint! "(ns foo {:clj-kondo/config '{:linters {:unused-private-var {:exclude [foo/f]}}}}) (defn- f []) (defn- g [])"))
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 8, :level :warning, :message "Unused private var user/foo"}
     {:file "<stdin>", :row 1, :col 29, :level :warning, :message "Unused private var user/bar"})
   (lint! "(defn- foo [] (foo)) (defn- bar ([] (bar 1)) ([_]))"))
  (assert-submaps2
   '({:file "<stdin>", :row 1, :col 24, :level :warning, :message "Unused private var user/Foo"}
     {:file "<stdin>", :row 1, :col 55, :level :warning, :message "Unused private var user/baz"})
   (lint! "(defprotocol ^:private Foo [] (bar [this]) (^:private baz [this]))"))
  (is (empty? (lint! "(ns foo) (defn- f []) (f)")))
  (is (empty? (lint! "(ns foo) (defn- f [])"
                     '{:linters {:unused-private-var {:exclude [foo/f]}}})))
  (is (empty? (lint! "
(defrecord ^:private SessionStore [session-service])
(deftype ^:private SessionStore2 [session-service])
(definterface ^:private SessionStore3)")))
  (is (empty? (lint! "(def ^:private _dude 1)")))
  (is (empty? (lint! "(defonce ^:private _dude 1)")))
  (is (empty? (lint! "(ns foo) (comment (defn- f []))")))
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 40, :level :warning, :message "Unused private var foo/f"})
   (lint! "(ns foo) (comment (defn- f [])) (defn- f [])"))
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 17, :level :warning, :message "Unused private var foo/f"})
   (lint! "(ns foo) (defn- f []) (comment (defn- f []))")))

(deftest definterface-test
  (is (empty? (lint! "(definterface Foo (foo [x]) (bar [x]))"
                     {:linters {:unused-binding {:level :warning}}}))))

(deftest cond->test
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 32,
      :level :error,
      :message "Expected: number, received: map."})
   (lint! "(let [m {:a 1}] (cond-> m (inc m) (assoc :a 1)))"
          {:linters {:type-mismatch {:level :error}}}))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 9,
      :level :error,
      :message "Expected: number, received: map."})
   (lint! "(cond-> {:a 1} (odd? 1) (inc))"
          {:linters {:type-mismatch {:level :error}}}))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 25,
      :level :error,
      :message "clojure.core/inc is called with 2 args but expects 1"})
   (lint! "(cond-> {:a 1} (odd? 1) (inc 1))"
          {:linters {:type-mismatch {:level :error}}})))

(deftest doto-test
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 7,
      :level :error,
      :message "Expected: number, received: map."})
   (lint! "(doto {} (inc))"
          {:linters {:type-mismatch {:level :error}}}))
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 10,
      :level :error,
      :message "clojure.core/inc is called with 3 args but expects 1"})
   (lint! "(doto {} (inc 1 2))"
          {:linters {:invalid-arity {:level :error}}}))

  ;; preventing false positives
  (is (empty? (lint! "(doto (java.util.ArrayList. [1 2 3]) (as-> a (.addAll a a)))"
                     {:linters {:unresolved-symbol {:level :error}}}))))

(deftest var-test
  (assert-submaps
   '({:file "<stdin>",
      :row 1,
      :col 19,
      :level :error,
      :message "clojure.core/var is called with 0 args but expects 1"}
     {:file "<stdin>",
      :row 1,
      :col 30,
      :level :error,
      :message "Unresolved symbol: y"})
   (lint! "(def x 1) (var x) (var) (var y)"
          {:linters {:unresolved-symbol {:level :error}}})))

(deftest consistent-alias-test
  (testing "symbol namespaces"
    (assert-submaps
     [{:file "<stdin>", :row 1, :col 39,
       :level :warning, :message #"Inconsistent.*str.*x"}]
     (lint! "(ns foo (:require [clojure.string :as x])) x/join"
            {:linters {:consistent-alias {:aliases '{clojure.string str}}}}))
    (is (empty? (lint! "(ns foo (:require [clojure.string])) clojure.string/join"
                       {:linters {:consistent-alias {:aliases '{clojure.string str}}}}))))
  (testing "string namespaces"
    (assert-submaps
     [{:file "<stdin>", :row 1, :col 32,
       :level :warning, :message #"Inconsistent.*react.*r"}]
     (lint! "(ns foo (:require [\"react\" :as r])) r/StrictMode"
            {:linters {:consistent-alias {:aliases '{react react}}}})))
  (testing "scoped namespaces"
    (assert-submaps
     [{:file "<stdin>", :row 1, :col 52,
       :level :warning, :message #"Inconsistent.*accordion.*acc"}]
     (lint! "(ns foo (:require [\"@radix-ui/react-accordion\" :as acc])) acc/Root"
            {:linters {:consistent-alias {:aliases '{"@radix-ui/react-accordion" accordion}}}}))))

(deftest unsorted-required-namespaces-test
  (assert-submaps
   [{:file "<stdin>"
     :row 1
     :col 31
     :level :warning
     :message "Unsorted namespace: abar.core"}]
   (lint! "(ns foo (:require [bar.core] [abar.core]))" {:linters {:unsorted-required-namespaces {:level :warning}}}))
  (assert-submaps
   [{:file "<stdin>"
     :row 1
     :col 21
     :level :warning
     :message "Unsorted namespace: abar.core"}]
   (lint! "(require 'bar.core 'abar.core)" {:linters {:unsorted-required-namespaces {:level :warning}}}))
  (testing "Duplicate requires are not reported as unsorted."
    (is (empty? (lint! "(ns foo (:require [cljs.core.async] [cljs.core.async]))"
                       {:linters {:unsorted-required-namespaces {:level :warning}
                                  :duplicate-require {:level :off}}}))))
  (testing "Duplicate requires are not reported when occurring in different clauses"
    (is (empty? (lint! "(ns foo (:require-macros [cljs.core.async.macros]) (:require [cljs.core.async]))"
                       {:linters {:unsorted-required-namespaces {:level :warning}}}))))

  (testing "string requires go on top"
    (assert-submaps
     '({:file "<stdin>", :row 1, :col 29, :level :warning, :message "Unsorted namespace: b.core"})
     (lint! "(ns foo (:require [a.core] [\"b.core\"]))" {:linters {:unsorted-required-namespaces {:level :warning}}}))
    (is (empty? (lint! "(ns foo (:require [\"b.core\"] [a.core]))" {:linters {:unsorted-required-namespaces {:level :warning}}}))))
  (is (empty? (lint! "(ns foo (:require [bar.core] [abar.core]))" {:linters {:unsorted-required-namespaces {:level :off}}})))
  (is (empty? (lint! "(ns foo (:require [abar.core] [bar.core]))" {:linters {:unsorted-required-namespaces {:level :warning}}})))
  (is (empty? (lint! "(ns foo (:require [abar.core] [bar.core]) (:import [java.lib JavaClass] [ajava.lib AnotherClass]))"
                     {:linters {:unsorted-required-namespaces {:level :warning}
                                :unused-import {:level :off}}})))
  (testing "linter can be activated or deactivated via namespace metadata"
    (assert-submaps
     '({:file "<stdin>", :row 6, :col 5, :level :warning, :message "Unsorted namespace: bar.foo"})
     (lint! "
(ns foo
  {:clj-kondo/config '{:linters {:unsorted-required-namespaces {:level :warning}}}}
  (:require
   [zoo.foo]
   [bar.foo]))")))
  (testing "For now CLJC branches are ignored"
    (is (empty? (lint! "
(ns foo
  (:require
    #?(:clj [foo.bar])
    [bar.foo]))"
                       {:linters {:unsorted-required-namespaces {:level :warning}
                                  :unused-import {:level :off}}}
                       "--lang" "cljc"))))
  (testing "a libspec in a :default branch is ignored"
    (is (empty? (lint! "(ns foo (:require #?(:cljs [z.z] :default [y.y]) [a.a]))"
                       {:linters {:unsorted-required-namespaces {:level :warning}}}
                       "--lang" "cljc"))))
  (is (empty? (lint! "(ns foo (:require [clojure.string] [clojure.test]))"
                     {:linters {:unsorted-required-namespaces {:level :warning}}}
                     "--lang" "cljs")))
  (testing "nested libspecs"
    (is (empty? (lint! "
(ns foo
  (:require [charlie]
            [delta
             [alpha]
             [bravo]]
            [echo]))

" {:linters {:unsorted-required-namespaces {:level :warning}}}))))
  (testing "namespaces in spliced reader conditionals are ignored"
    (is (empty? (lint! "(ns myname.myapp
  (:require
   [com.fulcrologic.fulcro.components]
   [taoensso.timbre]
   #?@(:cljs [[com.fulcrologic.fulcro.dom ]]
       :clj [[com.fulcrologic.fulcro.dom-server]])))"

                       {:linters {:unsorted-required-namespaces {:level :warning}}}
                       "--lang" "cljc"))))
  (testing "case insensitivity"
    (is (empty? (lint! "(ns foo (:require bar Bar))"
                       {:linters {:unsorted-required-namespaces {:level :warning}}}))))

  (testing ":case-insensitive"
    (is (empty? (lint! "(ns foo
  (:require
   [\"@mui/material/Menu$default\"]
   [\"@mui/material/Stack$default\"]
   [\"@mui/material/styles\"]
   [\"@mui/material/Typography$default\"]))"
                       {:linters {:unsorted-required-namespaces {:level :warning
                                                                 :sort :case-insensitive}}}
                       "--lang" "cljs"))))
  (testing ":case-sensitive"
    (is (empty? (lint! "(ns foo
  (:require
   [\"@mui/material/Menu$default\"]
   [\"@mui/material/Stack$default\"]
   [\"@mui/material/Typography$default\"]
   [\"@mui/material/styles\"]))"
                       {:linters {:unsorted-required-namespaces {:level :warning
                                                                 :sort :case-sensitive}}}
                       "--lang" "cljs")))))

(deftest unsorted-imports-test
  (assert-submaps2
   [{:file "<stdin>"
     :row 1
     :col 33
     :level :warning
     :message "Unsorted import: [abar.core Bar]"}]
   (lint! "(ns foo (:import [bar.core Foo] [abar.core Bar])) Foo Bar" {:linters {:unsorted-imports {:level :warning}}})))

(deftest unknown-ns-option-test
  (assert-submaps2
   [{:file "<stdin>"
     :row 1
     :col 9
     :level :warning
     :message "Unknown ns option: [clojure.set]"}]
   (lint! "(ns foo [clojure.set])" {:linters {:unknown-ns-option {:level :warning}}}))
  (assert-submaps2
   nil
   (lint! "(ns foo #_:clj-kondo/ignore [clojure.set])" {:linters {:unknown-ns-option {:level :warning}}}))
  (assert-submaps2
   [{:file "<stdin>"
     :row 1
     :col 34
     :level :warning
     :message "Unknown ns option: [clojure.set]"}]
   (lint! "(ns foo \"example\" {:no-doc true} [clojure.set])" {:linters {:unknown-ns-option {:level :warning}}})))

(deftest set!-test
  (assert-submaps '[{:col 13 :message #"arg"}]
                  (lint! "(declare x) (set! (.-foo x) 1 2 3)"))
  (is (empty? (lint! "(def x (js-obj)) (set! x -field 2)"
                     "--lang" "cljs"))))

(deftest absolute-path-namespace
  (is (empty? (lint! "(ns main.core (:require [\"/vendors/daterangepicker\"]))"
                     "--lang" "cljc" "--cache" "true"))))

(deftest import-syntax
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 19, :level :error, :message "Expected: package name followed by classes."})
   (lint! "(ns foo (:import [foo.bar]))"))
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 61, :level :error, :message "Expected: class symbol"}
     {:file "<stdin>", :row 1, :col 68, :level :error, :message "Expected: class symbol"})
   (lint! "(ns circle.http.api.v2.context (:import [circle.http.defapi :refer [defapi-with-auth]]))"))
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 18, :level :error, :message "import form is invalid: clauses must not be empty"})
   (lint! "(ns foo (:import ()))"))
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 10, :level :error, :message "import form is invalid: clauses must not be empty"})
   (lint! "(import '())")))

(deftest expected-class-symbol-test
  (is (empty?
       (with-out-str
         (lint! "(ns circle.http.api.v2.context (:import [circle.http.defapi :refer [defapi-with-auth]]))")))))

(deftest empty-require
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 19, :level :error, :message "require form is invalid: clauses must not be empty"})
   (lint! "(ns foo (:require []))"))
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 11, :level :error, :message "require form is invalid: clauses must not be empty"})
   (lint! "(require '[])")))

(deftest unquoted-namespace-config-test
  (assert-submaps '({:file "<stdin>", :row 4, :col 14, :level :warning, :message "Unsorted namespace: bar.foo"})
                  (lint! "
(ns foo {:clj-kondo/config {:linters {:unsorted-required-namespaces {:level :warning}}}}
  (:require [foo.bar]
            [bar.foo]))"))
  (assert-submaps '({:file "<stdin>", :row 4, :col 14, :level :warning, :message "Unsorted namespace: bar.foo"})
                  (lint! "
(ns ^{:clj-kondo/config {:linters {:unsorted-required-namespaces {:level :warning}}}} foo
  (:require [foo.bar]
            [bar.foo]))")))

(deftest conflicting-aliases-test
  (assert-submaps
   [{:file "<stdin>", :row 1, :col 50,
     :level :error, :message #"Conflicting alias for "}]
   (lint! "(ns foo (:require [foo.bar :as bar] [baz.bar :as bar]))"
          {:linters {:conflicting-alias {:level :error}
                     :unused-namespace {:level :off}}}))
  (is (empty? (lint! "(ns foo (:require [foo.bar :as foo-bar] [baz.bar :as baz]))"
                     {:linters {:conflicting-alias {:level :error}
                                :unused-namespace {:level :off}}})))
  (is (empty? (lint! "(ns foo (:require [foo.bar :as foo-bar] [baz.bar] [foo.baz :refer [fun muchfun]]))"
                     {:linters {:conflicting-alias {:level :error}
                                :unused-referred-var {:level :off}
                                :unused-namespace {:level :off}}})))
  (is (empty? (lint! "(ns foo (:require [foo.bar :as foo-bar] [foo.foo :as foo]))"
                     {:linters {:conflicting-alias {:level :error}
                                :unused-namespace {:level :off}}})))
  (testing "an alias equal to the current ns name resolves like any alias, issue #2929"
    (is (empty? (lint! "(ns json (:require [cheshire.core :as json]))
(defn parse-string [s] (json/parse-string s))"
                       {:linters {:conflicting-alias {:level :error}
                                  :unused-namespace {:level :off}}})))))

(deftest refer-test
  (is (empty? (lint! "(ns foo (:require [foo.bar :as foo-bar] [foo.baz :refer [asd]])) (foo-bar/bazbar) (asd)")))
  (assert-submaps
   [{:file "<stdin>", :row 1, :col 50,
     :level :warning, :message #"require with :refer"}]
   (lint! "(ns foo (:require [foo.bar :as foo-bar] [foo.baz :refer [asd]])) (foo-bar/bazbar) (asd)"
          {:linters {:refer {:level :warning}}}))
  (assert-submaps
   [{:file "<stdin>", :row 1, :col 50,
     :level :warning, :message #"require with :refer"}]
   (lint! "(ns foo (:require [foo.bar :as foo-bar] [foo.baz :refer :all])) (foo-bar/bazbar) (asd)"
          {:linters {:refer {:level :warning}
                     :refer-all {:level :off}}}))
  (assert-submaps
   [{:file "<stdin>", :row 1, :col 35,
     :level :warning, :message #"require with :refer"}]
   (lint! "(ns foo (:require-macros [foo.bar :refer [macro]])) (macro) "
          {:linters {:refer {:level :warning}
                     :refer-all {:level :off}}}
          "--lang" "cljs"))
  (assert-submaps
   [{:file "<stdin>", :row 1, :col 28,
     :level :warning, :message #"require with :refer-macros"}]
   (lint! "(ns foo (:require [foo.bar :refer-macros [macro]])) (macro) "
          {:linters {:refer {:level :warning}
                     :refer-all {:level :off}}}
          "--lang" "cljs"))
  (assert-submaps
   [{:file "<stdin>", :row 1, :col 20,
     :level :warning, :message #"require with :refer"}]
   (lint! "(require '[foo.bar :refer [macro]]) (macro) "
          {:linters {:refer {:level :warning}
                     :refer-all {:level :off}}}))
  (is (empty? (lint! "(ns foo (:require [foo.bar :as foo-bar])) (foo-bar/bazbar)"
                     {:linters {:refer {:level :warning}}})))
  (is (empty? (lint! "(ns foo (:require [clojure.test :refer [deftest]])) deftest"
                     '{:linters {:refer {:level :warning
                                         :exclude [clojure.test]}}}))))

(deftest missing-else-branch-test
  (assert-submaps
   [{:file "<stdin>",
     :row 1,
     :col 1,
     :level :warning,
     :message "Missing else branch."}
    {:file "<stdin>",
     :row 1,
     :col 13,
     :level :warning,
     :message "Missing else branch."}
    {:file "<stdin>",
     :row 1,
     :col 29,
     :level :warning,
     :message "Missing else branch."}
    {:file "<stdin>",
     :row 1,
     :col 46,
     :level :warning,
     :message "Missing else branch."}]
   (lint! "(if true 1) (if-not true 1) (if-let [x 1] x) (if-some [x 1] x)"))
  (is (empty? (lint! "(if true 1) (if-not true 1) (if-let [x 1] x) (if-some [x 1] x)"
                     {:linters {:missing-else-branch {:level :off}}})))
  (is (empty? (lint! "(if true 1) (if-not true 1) (if-let [x 1] x) (if-some [x 1] x)"
                     {:linters {:if {:level :off}}})))
  (is (empty? (lint! "(ns foo {:clj-kondo/config '{:linters {:missing-else-branch {:level :off}}}})
                      (if true 1) (if-not true 1) (if-let [x 1] x) (if-some [x 1] x)"
                     {:linters {:missing-else-branch {:level :warning}}})))
  (is (empty? (lint! "#_:clj-kondo/ignore (if true 1)"
                     {:linters {:missing-else-branch {:level :warning}}})))
  (is (empty? (lint! "(ns foo) (if true 1)"
                     {:linters {:missing-else-branch {:level :warning}}
                      :config-in-ns '{foo {:linters {:missing-else-branch {:level :off}}}}}))))

(deftest if-nil-return-test
  (assert-submaps
   [{:file "<stdin>",
     :row 1,
     :col 1,
     :level :warning,
     :message "For nil return, prefer when."}
    {:file "<stdin>",
     :row 1,
     :col 17,
     :level :warning,
     :message "For nil return, prefer when-not."}
    {:file "<stdin>",
     :row 1,
     :col 33,
     :level :warning,
     :message "For nil return, prefer when."}
    {:file "<stdin>",
     :row 1,
     :col 53,
     :level :warning,
     :message "For nil return, prefer when-let."}
    {:file "<stdin>",
     :row 1,
     :col 74,
     :level :warning,
     :message "For nil return, prefer when-some."}]
   (lint! "(if true 1 nil) (if true nil 1) (if-not true nil 1) (if-let [x 1] x nil) (if-some [x 1] x nil)"
          {:linters {:if-nil-return {:level :warning}}}))
  (is (empty? (lint! "(if-let [x 7] nil :foo)"
                     {:linters {:if-nil-return {:level :warning}, :unused-binding {:level :off}}})))
  (is (empty? (lint! "(if true 1 nil) (if true nil 1) (if-not true nil 1) (if-let [x 1] x nil) (if-some [x 1] x nil)"
                     {:linters {:if-nil-return {:level :off}}})))
  (is (empty? (lint! "(ns foo {:clj-kondo/config '{:linters {:if-nil-return {:level :off}}}})
                      (if true 1 nil) (if true nil 1) (if-not true nil 1) (if-let [x 1] x nil) (if-some [x 1] x nil)"
                     {:linters {:if-nil-return {:level :warning}}})))
  (is (empty? (lint! "#_:clj-kondo/ignore (if true 1 nil)"
                     {:linters {:if-nil-return {:level :warning}}})))
  (is (empty? (lint! "(ns foo) (if true 1 nil)"
                     {:linters {:if-nil-return {:level :warning}}
                      :config-in-ns '{foo {:linters {:if-nil-return {:level :off}}}}}))))

(deftest single-key-in-test
  (doseq [lang ["clj" "cljs"]]
    (assert-submaps
     '({:file "<stdin>",
        :row 1,
        :col 12,
        :level :warning,
        :message "get-in with single key"})
     (lint! "(get-in {} [:k])" "--lang" lang
            "--config" {:linters {:single-key-in {:level :warning}}})))

  (doseq [lang ["clj" "cljs"]]
    (assert-submaps
     '({:file "<stdin>",
        :row 1,
        :col 14,
        :level :warning,
        :message "assoc-in with single key"})
     (lint! "(assoc-in {} [:k] :v)" "--lang" lang
            "--config" {:linters {:single-key-in {:level :warning}}})))

  (doseq [lang ["clj" "cljs"]]
    (assert-submaps
     '({:file "<stdin>",
        :row 1,
        :col 15,
        :level :warning,
        :message "update-in with single key"})
     (lint! "(update-in {} [:k] inc)" "--lang" lang
            "--config" {:linters {:single-key-in {:level :warning}}})))

  (is (empty? (lint! "(get-in {} [:k1 :k2])" {:linters {:single-key-in {:level :warning}}})))
  (is (empty? (lint! "(get-in {} (keys-fn))" {:linters {:single-key-in {:level :warning}}})))
  (testing "don't throw exception when args are missing"
    (is (some? (lint! "(assoc-in)")))))

(deftest multiple-options-test

  (testing "multiple --lint option"
    (let [out (edn/read-string
               (with-out-str
                 (main "--lint" "corpus/case.clj"
                       "--lint" "corpus/defmulti.clj"
                       "--config" "{:output {:format :edn}}")))]

      (is (= #{"corpus/case.clj" "corpus/defmulti.clj"}
             (into #{} (comp (map :filename) (distinct)) (:findings out))))

      (is (= {:error 6 :warning 2 :info 0}
             (select-keys (:summary out) [:error :warning :info])))))

  (testing "multiple --config option"
    (let [out (edn/read-string
               (with-out-str
                 (main "--lint" "corpus/case.clj"
                       "--lint" "corpus/defmulti.clj"
                       "--config" "{:output {:format :edn}}"
                       "--config" "{:linters {:invalid-arity {:level :warning}}}")))]

      (is (= {:error 1 :warning 7 :info 0}
             (select-keys (:summary out) [:error :warning :info]))))))

(deftest config-dir-test
  (is (seq (lint! (io/file "corpus" "config_dir" "foo.clj")
                  {:linters {:unresolved-symbol {:level :error}}})))
  (is (empty (lint! (io/file "corpus" "config_dir" "foo.clj")
                    {:linters {:unresolved-symbol {:level :error}}}
                    "--config-dir" (.getPath (io/file "corpus" "config_dir"))))))

(deftest cljc-features-test
  (is (seq (lint! "(set! *warn-on-reflection* true)"
                  {:linters {:unresolved-symbol {:level :error}}}
                  "--lang" "cljc")))
  (is (empty? (lint! "(set! *warn-on-reflection* true)"
                     {:cljc {:features [:clj]}
                      :linters {:unresolved-symbol {:level :error}}}
                     "--lang" "cljc"))))

(deftest continue-on-invalid-token-code-test
  (assert-submaps
   '({:file "<stdin>", :row 2, :col 1, :level :error, :message "Invalid symbol: foo/."}
     {:file "<stdin>", :row 2, :col 1, :level :warning, :message "Unresolved namespace foo. Are you missing a require?"}
     {:file "<stdin>", :row 3, :col 1, :level :error, :message "clojure.core/inc is called with 0 args but expects 1"})
   (lint! "
foo/
(inc)"))
  (assert-submaps
   '({:file "<stdin>", :row 2, :col 1, :level :error, :message "clojure.core/inc is called with 0 args but expects 1"}
     {:file "<stdin>", :row 3, :col 1, :level :error, :message "Invalid symbol: foo/."}
     {:file "<stdin>", :row 3, :col 1, :level :warning, :message "Unresolved namespace foo. Are you missing a require?"})
   (lint! "
(inc)
foo/"))
  (testing "end-col"
    (assert-submaps
     [{:type :syntax, :filename "<stdin>", :row 1, :col 1, :end-row 1, :end-col 6, :message "Invalid symbol: dude/.", :level :error}
      {:end-row 1, :type :unresolved-namespace, :level :warning,
       :filename "<stdin>", :col 1, :end-col 6, :message "Unresolved namespace dude. Are you missing a require?", :row 1}]
     (-> (with-in-str "dude/" (clj-kondo/run! {:lint ["-"]}))
         :findings))))

(deftest continue-on-invalid-keyword-test
  (assert-submaps
   '({:file "<stdin>", :row 2, :col 1, :level :error, :message "A single colon is not a valid keyword."}
     {:file "<stdin>", :row 3, :col 1, :level :error, :message "clojure.core/inc is called with 0 args but expects 1"})
   (lint! "
:
(inc)")))

(deftest continue-after-delimiter-mismatch-trailing-delimiters-or-eof
  (doseq [s ["(]  x",  "()) x", "(   x"]]
    (assert-submaps
     '({:file "<stdin>", :row 1, :col 5, :level :error, :message "Unresolved symbol: x"})
     (lint! s {:linters {:unresolved-symbol {:level :error}
                         :syntax {:level :off}}}))))

(deftest nested-fn-literal-test
  (assert-submaps
   '({:file "<stdin>", :row 2, :col 7, :level :error, :message "Nested #()s are not allowed"})
   (lint! "
#(inc #(inc %))")))

(deftest destructuring-syntax-test
  (testing "Clojure 1.13 alpha4: :or accepts literal keys"
    (is (empty?
         (lint! "(defn baz [a & {:keys [c] :or {:c 10}}] (* a c))")))
    (is (empty?
         (lint! "(defn baz [a & {:strs [c] :or {\"c\" 10}}] (* a c))"))))
  (testing "the :or map is data, a key is never evaluated"
    (is (empty? (lint! "(defn baz [a & {:keys [c] :or {[c] 10}}] (* a c))"
                       '{:linters {:unused-binding {:level :warning}}})))
    (is (empty? (lint! "(defn baz [a & {:keys [c] :or {(foo) 10}}] (* a c))"
                       '{:linters {:unresolved-symbol {:level :error}
                                   :unused-binding {:level :warning}}}))))
  (testing ":or key that is a qualified symbol"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 32, :level :warning,
        :message "foo/c is not bound in this destructuring form"})
     (lint! "(defn baz [a & {:keys [c] :or {foo/c 10}}] (* a c))"
            '{:linters {:unused-binding {:level :warning}}})))
  (testing "TODO: restrict :flds to ClojureDart only"
    (is (empty?
         (lint! "(defn baz [a & {:flds [c]}] (* a c))")))))

(deftest do-template-test
  (assert-submaps
   '({:file "<stdin>", :row 4, :col 4, :level :error, :message "Unresolved symbol: f"}
     {:file "<stdin>", :row 4, :col 6, :level :error, :message "Unresolved symbol: g"})
   (lint! "(require '[clojure.template :as templ])
(templ/do-template [a b] (def a b) x 1 y 2)
(+ x y)
(+ f g)"
          {:linters {:unresolved-symbol {:level :error}}})))

(deftest def-and-alias-with-qualified-symbols
  (testing "see GH-1326"
    (is (empty? (lint! "(ns foo) (alias 'f 'foo) (declare f/x) f/x x (def f/x 1)")))
    (is (empty? (lint! "(ns foo) (declare foo/x) foo/x x (def foo/x 1)")))
    (assert-submaps (lint! "(declare foo/x) foo/x x (def foo/x 1)")
                    '({:file "<stdin>", :row 1, :col 10, :level :error, :message "Invalid var name: foo/x"}
                      {:file "<stdin>", :row 1, :col 17, :level :warning,
                       :message "Unresolved namespace foo. Are you missing a require?"}
                      {:file "<stdin>", :row 1, :col 30, :level :error, :message "Invalid var name: foo/x"}))))

(deftest issue-1366-conflicting-user-ns
  (let [expected-filename (tu/normalize-filename "corpus/issue-1366/dir-1/user.clj")]
    (is (apply = expected-filename
               (map (comp tu/normalize-filename
                          :filename)
                    (:findings (clj-kondo/run! {:lint ["corpus/issue-1366/dir-1"
                                                       "corpus/issue-1366/dir-2"]})))))))

(deftest loop-without-recur
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 1, :level :warning, :message "Loop without recur."})
   (lint! "(loop [])" {:linters {:loop-without-recur {:level :warning}}}))
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 1, :level :warning, :message "Loop without recur."})
   (lint! "(loop [] (fn [] (recur)))" {:linters {:loop-without-recur {:level :warning}}}))
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 1, :level :warning, :message "Loop without recur."})
   (lint! "(loop [] (future (recur)))" {:linters {:loop-without-recur {:level :warning}}}))
  (is (empty? (lint! "(loop [] (recur))" {:linters {:loop-without-recur {:level :warning}}}))))

(deftest as-alias-test
  (assert-submaps2
   '(#_{:file "<stdin>", :row 1, :col 20, :level :warning, :message "namespace foo.bar is required but never used"}
     {:file "<stdin>", :row 1, :col 44, :level :warning, :message "Unresolved namespace fx. Are you missing a require?"})
   (lint! "(ns foo (:require [foo.bar :as-alias fb])) ::fx/bar"))
  (is (empty? (lint! "(ns foo (:require [foo.bar :as-alias fb])) ::fb/bar")))
  (is (empty? (lint! "(ns foo (:require [foo :as-alias fb])) `fb/bar"
                     {:linters {:self-requiring-namespace {:level :warning}}}))))

(deftest as-aliased-var-usage-test
  (assert-submaps2
   [{:row 1, :col 44, :level :warning, :message "Namespace only aliased but wasn't loaded: foo.bar"}]
   (lint! "(ns foo (:require [foo.bar :as-alias fb])) fb/bar"))
  (assert-submaps2
   [{:row 1, :col 45, :level :warning, :message "Namespace only aliased but wasn't loaded: foo.bar"}]
   (lint! "(ns foo (:require [foo.bar :as-alias fb])) (fb/bar)"))
  (assert-submaps2
   [{:row 1, :col 45, :level :warning, :message "Namespace only aliased but wasn't loaded: foo.bar"}]
   (lint! "(ns foo (:require [foo.bar :as-alias fb])) (foo.bar/bar)"))
  (assert-submaps2
   [{:file "<stdin>", :row 1, :col 47, :level :warning, :message "Namespace only aliased but wasn't loaded: foo.bar"}]
   (lint! "(ns foo (:require [foo.bar :as-alias fb])) `[~fb/bar]"))
  (is (empty? (lint! "(ns foo (:require [foo.bar :as-alias fb])) ::fb/bar")))
  (is (empty? (lint! "(ns foo (:require [foo.bar :as-alias fb])) `fb/bar"))))

(deftest ns-unmap-test
  (assert-submaps2
   '({:file "<stdin>"
      :row 1
      :col 26
      :level :warning
      :message "Unused excluded var: inc"}
     {:file "<stdin>", :row 1, :col 32, :level :error, :message "Unresolved symbol: inc"})
   (lint! "(ns foo) (ns-unmap *ns* 'inc) (inc 1)"
          {:linters {:unresolved-symbol {:level :error}
                     :unused-excluded-var {:level :warning}}}))
  (is (empty? (lint! "(doseq [sym ['foo 'bar 'baz]] (ns-unmap *ns* sym))"
                     {:linters {:unused-binding {:level :warning}}})))
  (is (empty? (lint! (io/file "corpus" "issue_2259.clj")
                     {:linters {:redefined-var {:level :warning}}})))
  (testing "a reference to a var before ns-unmap resolves"
    (is (empty? (lint! "(ns foo) (def a 1) (inc a) (ns-unmap *ns* 'a) (defn f [] (f)) (ns-unmap *ns* 'f)"
                       {:linters {:unresolved-symbol {:level :error}}}))))
  (testing "a second def after ns-unmap is a redefined var"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 49, :level :warning, :message "redefined var #'foo/a"})
     (lint! "(ns foo) (def a 1) (ns-unmap *ns* 'a) (def a 2) (def a 3)"
            {:linters {:redefined-var {:level :warning}}}))))

(deftest duplicate-files
  (is (empty? (lint! [(io/file "corpus" "simple_test")
                      (io/file "corpus" "simple_test" "a_test.clj")]
                     "--config" "{:linters {:redefined-var {:level :error}}}"))))

(deftest main-without-gen-class
  (is (= '({:file "<stdin>", :row 5, :col 1, :level :warning, :message "Main function without gen-class."})
         (lint! "(ns foo
  {:clj-kondo/config {:linters {:main-without-gen-class {:level :warning}}}}
  #_(:gen-class))

(defn -main [& _args])
")))
  (is (empty?
       (lint! "(ns foo
  {:clj-kondo/config {:linters {:main-without-gen-class {:level :warning}}}}
  (:gen-class))

(defn -main [& _args])
")))
  (testing "in CLJS you'll never get a warning"
    (is (empty?
         (lint! "(ns foo
  {:clj-kondo/config {:linters {:main-without-gen-class {:level :warning}}}})
(defn -main [& _args])
" "--lang" "cljs"))))
  (testing "gen-class as macro outside ns form"
    (is (empty?
         (lint! "
(ns foo
  {:clj-kondo/config {:linters {:main-without-gen-class {:level :warning}}}})

(gen-class)

(defn -main [])
")))))

(deftest CLJS-3330-deprecate-global-goog-modules
  ;; see https://github.com/clojure/clojurescript/pull/108/files#diff-e4675a7819e3cdf480a73075d43ad0da83dd66b0f0a87d399c586a87fa41c140
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 2, :level :warning,
      :message "Unresolved namespace goog.object. Are you missing a require?"})
   (lint! "(goog.object/get #js {:a 1} \"a\")"
          "--lang" "cljs")))

(deftest clojure-test-check-properties-for-all-test
  (is (empty? (lint! "(require '[clojure.test.check.properties :refer [for-all]]
                               '[clojure.test.check.generators :as gen])
          (for-all [a gen/large-integer
                    b gen/large-integer]
            (>= (+ a b) a))"
                     {:linters {:unresolved-symbol {:level :error}}}))))

(deftest clojure-test-check-defspec-test
  (is (empty? (lint! "(ns foo (:require [clojure.test.check.clojure-test :refer [defspec]] [clojure.test.check.properties :as prop] [clojure.test.check.generators :as gen])) (defspec my-prop 100 (prop/for-all [x gen/small-integer] (int? x))) (my-prop) (my-prop 1000) (my-prop 1000 :max-size 50)"
                     '{:linters {:unresolved-symbol {:level :error}
                                 :invalid-arity {:level :error}
                                 :missing-docstring {:level :warning}}})))
  (assert-submaps2
   [{:file "<stdin>", :row 1, :col 211, :level :error, :message "Unresolved symbol: intt?"}]
   (lint! "(ns foo (:require [clojure.test.check.clojure-test :refer [defspec]] [clojure.test.check.properties :as prop] [clojure.test.check.generators :as gen])) (defspec my-prop 100 (prop/for-all [x gen/small-integer] (intt? x)))"
          '{:linters {:unresolved-symbol {:level :error}}})))

(deftest special-form-test
  (is (empty?
       (lint! "(defn new [] :foo)
               (new js/Date 2022 1 1 1 1)"
              "--lang" "cljs")))
  (is (empty?
       (lint! "(defn new [] :foo)
               (new String \"foo\")"
              "--lang" "clj"))))

(deftest ignore-config-test
  (assert-submaps2
   [{:row 1,
     :col 9,
     :level :warning,
     :message "unused binding x"}]
   (lint! "x (let [x x])"
          {:linters {:unresolved-symbol {:level :off}
                     :unused-binding {:level :warning}
                     :redundant-let-binding {:level :off}}
           :ignore [:unresolved-symbol]})))

(deftest output-langs-test
  (assert-submaps2
   [{:file "<stdin>", :row 1, :col 9, :level :error, :message "Unresolved symbol: x [clj]"}
    {:file "<stdin>", :row 1, :col 17, :level :error, :message "Unresolved symbol: y [cljs]"}]
   (lint! "#?(:clj x :cljs y)"
          {:output {:langs true}
           :linters {:unresolved-symbol {:level :error}}}
          "--lang" "cljc"))
  (assert-submaps2
   [{:file "<stdin>",
     :row 1,
     :col 1,
     :level :error,
     :message "Unresolved symbol: x"}]
   (lint! "x"
          {:output {:langs true}
           :linters {:unresolved-symbol {:level :error}}}
          "--lang" "clj")))

(deftest fn-literal-in-edn-test
  (assert-submaps2
   '({:file "<stdin>", :row 1, :col 5, :level :error, :message "#()s are not allowed in EDN"})
   (lint! "{:a #()}" "--lang" "edn")))

(deftest regex-literal-in-edn-test
  (assert-submaps2
   '({:file "<stdin>", :row 1, :col 5, :level :error, :message "Regex literals are not allowed in EDN"})
   (lint! "{:a #\"\"}" "--lang" "edn")))

(deftest lint-cljd-files
  (is (seq (lint! (io/file "corpus" "clojure_dart")
                  {:linters {:unresolved-symbol {:level :error}}}))))

(deftest feature-keyword-test
  (assert-submaps
   '({:file "corpus/feature_syntax.cljc", :row 8, :col 6, :level :error, :message "Feature should be a keyword"})
   (lint! (io/file "corpus" "feature_syntax.cljc"))))

(deftest exclude-files-test
  (is (seq (lint! (io/file "corpus" "feature_syntax.cljc"))))
  (is (empty? (lint! (io/file "corpus" "feature_syntax.cljc") {:exclude-files "feature_syntax.cljc$"}))))

(deftest parse-opts-test
  (is (= ["src"] (:lint (#'clj-kondo.main/parse-opts ["--lint" "src"]))))
  (is (= ["src"] (:lint (#'clj-kondo.main/parse-opts ["--lint=src"]))))
  (is (= ["src" "test"] (:lint (#'clj-kondo.main/parse-opts ["--lint=src" "--lint=test"]))))
  (is (= "error" (:fail-level (#'clj-kondo.main/parse-opts ["--fail-level" "error"]))))
  (is (= "error" (:fail-level (#'clj-kondo.main/parse-opts ["--fail-level=error"])))))

(deftest import-illegal-token
  (let [expected (list {:file "<stdin>", :row 1, :col 9, :level :error, :message "Import target is not a package"})]
    (assert-submaps2 expected (lint! "(import \"\")"))
    (assert-submaps2 expected (lint! "(import 3.14)"))
    (assert-submaps2 expected (lint! "(import -1)"))))

(deftest underscore-in-ns

  (let [expected #(list {:file "<stdin>"
                         :row 1 :col 5
                         :level :warning
                         :message (str "Avoid underscore in namespace name: " %)})]

    (assert-submaps2 (expected "beep_boop") (lint! "(ns beep_boop)"))
    (assert-submaps2 (expected "beep_") (lint! "(ns beep_)"))
    (assert-submaps2 (expected "_boop") (lint! "(ns _boop)"))
    (assert-submaps2 (expected "never_give.you-up") (lint! "(ns never_give.you-up)"))
    (assert-submaps2 (expected "a.large-smelly_dog") (lint! "(ns a.large-smelly_dog)"))))

(deftest clojure-1-12-test
  (is (empty? (lint! "(partitionv 2 [1 2 3])"
                     {:linters {:unresolved-symbol {:level :error}}}
                     "--cache" "false")))
  (assert-submaps2 '({:file "<stdin>", :row 1, :col 1, :level :error, :message "clojure.core/partitionv is called with 0 args but expects 2, 3 or 4"})
                   (lint! "(partitionv)"
                          {:linters {:invalid-arity {:level :error}}}
                          "--cache" "false")))

(deftest refer-all-doesnt-import-class-test
  (lint! (fs/file "corpus" "issue-2223" "a.clj")
         "--cache" (fs/file "corpus" "issue-2223" ".clj-kondo"))
  (is (empty? (lint! (fs/file "corpus" "issue-2223" "b.clj")
                     {:linters {:unused-import {:level :error}}}
                     "--cache" (fs/file "corpus" "issue-2223" ".clj-kondo")))))

(deftest multiple-async-in-deftest-test
  (assert-submaps '({:file "<stdin>", :row 1, :col 76, :level :warning, :message "Only the first async test of a deftest will run"})
                  (lint! "(ns foo (:require [cljs.test :as t])) (t/deftest foo (t/async done (done)) (t/async done (done)))"
                         {:linters {:multiple-async-in-deftest {:level :warning}}})))

(deftest invalid-fn-name-test
  (assert-submaps
   '({:file "<stdin>", :row 1, :col 7, :level :error, :message "Function name must be simple symbol but got: :foo"}
     {:file "<stdin>", :row 1, :col 20, :level :error, :message "Function name must be simple symbol but got: :foo"}
     {:file "<stdin>", :row 1, :col 33, :level :error, :message "Function name must be simple symbol but got: \"foo\""})
   (lint! "(defn :foo []) (fn :foo []) (fn \"foo\" [])")))

(deftest lint-stdin-exclude-files-test
  (is (empty?
       (:findings
        (with-in-str (slurp (str (io/file "corpus" "exclude-files-stdin" "foo.clj")))
          (clj-kondo/run!
           {:lint ["-"]
            :filename (str (io/file "corpus" "exclude-files-stdin" "foo.clj"))
            :config-dir (str (io/file "corpus" "exclude-files-stdin" ".clj-kondo"))}))))))

(deftest lint-java-static-field-call-test
  (is (assert-submaps2
       '({:file "corpus/static_field_call.clj",
          :row 5,
          :col 1,
          :level :error,
          :message
          "Static fields should be referenced without parens unless they are intended as function calls"}
         {:file "corpus/static_field_call.clj",
          :row 8,
          :col 1,
          :level :error,
          :message
          "Static fields should be referenced without parens unless they are intended as function calls"}
         {:file "corpus/static_field_call.clj",
          :row 9,
          :col 1,
          :level :error,
          :message
          "Static fields should be referenced without parens unless they are intended as function calls"}
         {:file "corpus/static_field_call.clj",
          :row 11,
          :col 1,
          :level :error,
          :message
          "Static fields should be referenced without parens unless they are intended as function calls"}
         {:file "corpus/static_field_call.clj",
          :row 12,
          :col 1,
          :level :error,
          :message
          "Static fields should be referenced without parens unless they are intended as function calls"})
       (lint! (io/file "corpus" "static_field_call.clj"))))
  (is (empty? (lint! "#_:clj-kondo/ignore (System/err)")))
  (is (empty? (lint! "(ns foo) (System/err)"
                     '{:config-in-ns {foo {:linters {:java-static-field-call {:level :off}}}}})))
  (is (empty? (lint! "(ns foo) (defmacro foo [x] x) (foo (System/err))"
                     '{:config-in-call {foo/foo {:linters {:java-static-field-call {:level :off}}}}})))
  (is (empty? (lint! "(Thread/interrupted)"
                     '{:linters {:java-static-field-call {:level :error}}}))))

(deftest lint-without-kondo-dir-test
  (let [user-dir (System/getProperty "user.dir")]
    (fs/with-temp-dir [dir {}]
      (System/setProperty "user.dir" (str dir))
      (fs/copy-tree (fs/file "corpus" "issue-2254") dir)
      (assert-submaps2
       [{:row 3, :col 1, :level :error, :message "Unresolved symbol: z"}]
       (:findings (clj-kondo/run! {:lint [(fs/file dir)]
                                   :config
                                   {:linters {:unresolved-symbol {:level :error}}}}))))
    (System/setProperty "user.dir" user-dir)))

(deftest shadowed-fn-param-test
  (is (assert-submaps2
       '({:file "<stdin>", :row 1, :col 8, :level :warning, :message "Shadowed fn param: x"})
       (lint! "(fn [x x] x)" {:linters {:shadowed-fn-param {:level :warning}}})))
  (is (assert-submaps2
       '({:file "<stdin>", :row 1, :col 14, :level :warning, :message "Shadowed fn param: x"})
       (lint! "(defn foo [x x] x)" {:linters {:shadowed-fn-param {:level :warning}}})))
  (is (empty? (lint! "(fn [x #_:clj-kondo/ignore x] x)" {:linters {:shadowed-fn-param {:level :warning}}}))))

(deftest issue-2361-test
  (is (empty? (lint! "
(defprotocol PDFDocument)

(extend-protocol PDFDocument
  #_:clj-kondo/ignore
  (Class/forName \"[B\"))"))))

(deftest issue-2322-test
  (assert-submaps2
   '({:row 3, :col 1, :level :error, :message "Invalid unicode literal: \\u12345."}
     {:row 4, :col 1, :level :error, :message "Invalid unicode literal: \\uxyz."}
     {:row 5, :col 1, :level :error, :message "Invalid octal escape sequence in a character literal:o12345. Octal escape sequences must be 3 or fewer digits."}
     {:row 6, :col 1, :level :error, :message "Octal escape sequence must be in range [0, 377]."}
     {:row 7, :col 1, :level :error, :message "Unsupported character: spcae."})
   (lint! (io/file "corpus/invalid_characters.clj")))
  (assert-submaps2
   '({:file "corpus/invalid_literals.clj", :row 3, :col 1, :level :error, :message "A single colon is not a valid keyword."}
     {:file "corpus/invalid_literals.clj", :row 4, :col 1, :level :error, :message "A single colon is not a valid keyword."}
     {:file "corpus/invalid_literals.clj", :row 5, :col 1, :level :error, :message "Invalid keyword: foo:."}
     {:file "corpus/invalid_literals.clj", :row 6, :col 1, :level :error, :message "Invalid symbol: foo:."}
     {:file "corpus/invalid_literals.clj", :row 7, :col 1, :level :error, :message "Invalid symbol: foo/."}
     {:file "corpus/invalid_literals.clj", :row 7, :col 1, :level :warning, :message "Unresolved namespace foo. Are you missing a require?"}
     {:file "corpus/invalid_literals.clj", :row 8, :col 1, :level :error, :message "Invalid keyword: foo/."}
     {:file "corpus/invalid_literals.clj", :row 9, :col 1, :level :error, :message "EOF while reading."}
     {:file "corpus/invalid_literals.clj", :row 10, :col 1, :level :error, :message "Invalid token: ##NAN"})
   (lint! (io/file "corpus/invalid_literals.clj"))))

(deftest issue-2400-test
  (assert-submaps
   '({:file "<stdin>", :row 2, :col 25, :level :warning, :message "Unused import TheClazz"}
     {:file "<stdin>", :row 2, :col 36, :level :warning, :message "Unresolved namespace NoClazz. Are you missing a require?"})
   (lint! "(deftype Dude []) Dude/new (defrecord Foo []) Foo/new
          (import [dude TheClazz]) NoClazz/new"
          {:linters {:unresolved-symbol {:level :warning}
                     :unresolved-namespace {:level :warning}
                     :unused-import {:level :warning}}})))

(deftest issue-2490-test
  (is (empty? (lint! "^{:clj-kondo/ignore [:unresolved-symbol]} x
^{:clj-kondo/ignore [:unresolved-symbol]} y"
                     {:linters {:unresolved-symbol {:level :warning}}}))))

(deftest issue-2512-test
  (is (empty? (lint! "(ns lib-python)

(defmacro #_:clj-kondo/ignore py. [_& args])

(ns foobar
  (:require [lib-python :as p :refer [py.]]))

(def #_:clj-kondo/ignore my. (fn [_]))

(declare x)

(p/py. x 'length)
(py. x 'length)

(my. \"dude\")
"
                     {:linters {:unresolved-symbol {:level :warning}
                                :aliased-referred-var {:level :off}}}))))

(deftest issue-2511-test
  (assert-submaps2 '({:file "<stdin>", :row 3, :col 1, :level :error, :message "clojure.core/cond-> is called with 0 args but expects 1 or more"}
                     {:file "<stdin>", :row 4, :col 1, :level :error, :message "clojure.core/cond->> is called with 0 args but expects 1 or more"} {:file "<stdin>", :row 5, :col 1, :level :error, :message "clojure.core/defmethod is called with 0 args but expects 2 or more"}
                     {:file "<stdin>", :row 6, :col 1, :level :error, :message "clojure.core/doto is called with 0 args but expects 1 or more"}
                     {:file "<stdin>", :row 9, :col 1, :level :warning, :message "Unresolved symbol: x"})
                   (lint! "(ns repro)

(cond->)
(cond->>)
(defmethod)
(doto)
#_(ns)

x"
                          {:linters {:unresolved-symbol {:level :warning}}})))

(deftest issue-1894-defstruct-test
  (assert-submaps2
   '[{:file "<stdin>", :row 1, :col 27, :level :error, :message "Unresolved symbol: x"}]
   (lint! "(defstruct Dude :foo :bar x) Dude" {:linters {:unresolved-symbol {:level :error}}})))

(deftest issue-3076-test
  (testing "a bare alias of a linted CLJS namespace is an unresolved symbol"
    (assert-submaps2
     '({:file "<stdin>", :row 1, :col 68, :level :error, :message "Unresolved symbol: bar"})
     (lint! "(ns bug.bar) (def a nil) (ns bug.foo (:require [bug.bar :as bar])) bar (bar/a)"
            {:linters {:unresolved-symbol {:level :error}}}
            "--lang" "cljs")))
  (testing "an excluded bare alias of a linted CLJS namespace reports nothing"
    (is (empty? (lint! "(ns bug.bar) (def a nil) (ns bug.foo (:require [bug.bar :as bar] [malli.core :as m])) (m/=> bar :any) (bar/a)"
                       {:linters {:unresolved-symbol {:level :error :exclude '[(malli.core/=>)]}}}
                       "--lang" "cljs"))))
  (testing "a full Closure namespace name is a use of its aliased require"
    (is (empty? (lint! "(ns foo (:require [goog.net.XhrIo :as xhr])) (defprotocol IFoo (foo [_])) (extend-type goog.net.XhrIo IFoo (foo [_]))"
                       {:linters {:unresolved-symbol {:level :error}}}
                       "--lang" "cljs")))
    (is (empty? (lint! "(ns foo (:require [goog.Uri :as uri])) (goog.Uri.)"
                       {:linters {:unresolved-symbol {:level :error}}}
                       "--lang" "cljs")))))

(deftest issue-2687-test
  (is (empty? (lint! "(ns foo (:require-global [Dude :as b])) (b/dude) b (new b)"
                     {:linters {:unresolved-symbol {:level :error}}}
                     "--lang" "cljs")))
  (is (empty? (lint! "(ns foo (:refer-global :only [String])) String String/new (String/.length \"foo\")"
                     {:linters {:unresolved-symbol {:level :error}}}
                     "--lang" "cljs")))
  (is (empty? (lint! "(ns foo (:refer-global :only [String] :rename {String Str})) Str Str/new (Str/.length \"foo\")"
                     {:linters {:unresolved-symbol {:level :error}}}
                     "--lang" "cljs")))
  (assert-submaps2 [{:file "<stdin>",
                     :row 1,
                     :col 66,
                     :level :error,
                     :message "Unresolved symbol: String"}]
                   (lint! "(ns foo (:refer-global :only [String] :rename {String Str})) Str String"
                          {:linters {:unresolved-symbol {:level :error}}}
                          "--lang" "cljs")))

(deftest unexpected-error-test
  (testing "an unexpected error returns 124 and prints Unexpected error. Please report an issue."
    (let [e (doto (OutOfMemoryError.) (.setStackTrace (make-array StackTraceElement 0)))
          err (java.io.StringWriter.)]
      (with-redefs [main (fn [& _] (throw e))
                    core-impl/dev? (delay false)]
        (is (= 124 (binding [*err* err] (exit-code "--lint" "-"))))
        (is (str/includes? (str err) "Unexpected error. Please report an issue."))))))

;;;; Scratch

(comment
  (inline-def-test)
  (redundant-let-test)
  (redundant-do-test)
  (exit-code-test)
  (t/run-tests))
