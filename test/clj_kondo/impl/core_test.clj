(ns clj-kondo.impl.core-test
  (:require
   [clj-kondo.core :as clj-kondo]
   [clj-kondo.impl.analyzer :as ana]
   [clj-kondo.impl.core :as core-impl]
   [clojure.test :refer [deftest is testing]]))

(def code
  "(ns foo)
   (defn pick [m k] (get m k))
   (defn f [m] (let [x (:a m)] (when (pick m 0) x)))
   (let [{:keys! [y]} {:y 1}] y)")

(defn lint-ctx [opts]
  (let [ctx (atom nil)
        index core-impl/index-defs-and-calls]
    (with-redefs [core-impl/index-defs-and-calls (fn [c] (reset! ctx c) (index c))]
      (with-in-str code
        (clj-kondo/run! (merge {:lint ["-"] :cache false} opts))))
    @ctx))

(defn ns-bindings [ctx]
  (for [[_ by-lang] @(:namespaces ctx)
        [_ nss] by-lang
        [_ ns] nss
        b (:bindings ns)]
    b))

(deftest lint-data-test
  (testing "a lint run keeps keyword lookups, deferred conditions, required keys inits and bindings"
    (let [ctx (lint-ctx {})]
      (is (seq @(:kw-lookups ctx)))
      (is (seq @(:deferred-conditions ctx)))
      (is (seq @(:required-keys-inits ctx)))
      (is (seq (ns-bindings ctx)))))
  (doseq [opts [{:dependencies true}
                {:skip-lint true :config {:analysis {:locals true}}}]]
    (testing (str (pr-str opts) " keeps no keyword lookups, deferred conditions, required keys inits or bindings")
      (let [ctx (lint-ctx opts)]
        (is (some? ctx))
        (is (nil? (some-> (:kw-lookups ctx) deref count)))
        (is (nil? (some-> (:deferred-conditions ctx) deref count)))
        (is (nil? (some-> (:required-keys-inits ctx) deref count)))
        (is (empty? (ns-bindings ctx)))))))

(deftest parallel-error-test
  (testing "run! with :parallel rethrows a StackOverflowError from a worker"
    (with-redefs [ana/analyze-input (fn [& _] (throw (StackOverflowError.)))]
      (let [result (future
                     (try
                       (with-in-str "(ns foo)"
                         (clj-kondo/run! {:lint ["-"] :parallel true :cache false}))
                       :no-error
                       (catch StackOverflowError _ :thrown)))]
        (is (= :thrown (deref result 10000 :timeout)))
        (future-cancel result)))))
