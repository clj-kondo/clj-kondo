(ns clj-kondo.nextjournal.ductile-test
  (:require
   [babashka.fs :as fs]
   [babashka.process :as p]
   [clj-kondo.core :as clj-kondo]
   [clj-kondo.test-utils :refer [assert-submaps2]]
   [clojure.edn :as edn]
   [clojure.pprint :as pp]
   [clojure.string :as str]
   [clojure.test :as t :refer [deftest is testing]]))

(deftest ductile-test
  (if (System/getenv "GITHUB_DUCTILE_PAT")
    (let [test-regression-checkouts (fs/file "test-regression" "checkouts")
          _ (fs/create-dirs test-regression-checkouts)
          dir (fs/file test-regression-checkouts "ductile")
          config-dir (fs/file dir ".clj-kondo")
          sha "7a8ac74ccbb6962632215137f56ec75999b93d51"
          url "https://github.com/nextjournal/ductile"
          ;; git reads the token from the environment, never from the URL
          git (fn [dir & args]
                (apply p/shell {:dir dir} "git"
                       "-c" "credential.helper="
                       "-c" "credential.helper=!f() { echo username=x-access-token; echo \"password=$GITHUB_DUCTILE_PAT\"; }; f"
                       args))]
      (if (fs/exists? dir)
        ;; a checkout from an older run holds a token in its remote URL
        (git dir "remote" "set-url" "origin" url)
        (git test-regression-checkouts "clone" "--no-checkout" "--depth" "1" url))
      (git dir "fetch" "--depth" "1" "origin" sha)
      (git dir "fetch" "--depth" "1" "origin" sha)
      (git dir "checkout" "--no-overlay" sha "src" "resources" "dev" "test" "bb" ".clj-kondo" "deps.edn")
      (fs/delete-tree (fs/file config-dir ".cache"))
      (let [cp (-> (p/shell {:dir dir :out :string} "clojure -Spath") :out str/trim)]
        (clj-kondo/run! {:config-dir config-dir ;; important to pass this to set the right dir for copy-configs!
                         :copy-configs true
                         :lint [cp]
                         :dependencies true
                         :parallel true}))
      (let [paths (mapv #(str (fs/file dir %)) ["src" "test" "bb" "dev"])
            _ (clj-kondo/run! {:config-dir config-dir
                               :lint paths
                               :repro true})
            lint-result (clj-kondo/run! {:config-dir config-dir
                                         :lint paths
                                         :repro true})
            findings (:findings lint-result)
            _ (when (System/getenv "CLJ_KONDO_REGRESSION_UPDATE")
                (spit "test-regression/clj_kondo/nextjournal/ductile-findings.edn" (with-out-str (clojure.pprint/pprint findings))))
            expected (edn/read-string (slurp "test-regression/clj_kondo/nextjournal/ductile-findings.edn"))]
        (assert-submaps2 expected findings)))
    (println "GITHUB_DUCTILE_PAT not set, skipping ductile test")))
