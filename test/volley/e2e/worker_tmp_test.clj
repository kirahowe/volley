(ns volley.e2e.worker-tmp-test
  "`:worker-tmp?`: each worker process has an empty temporary folder of its
  own, and nothing is left of it after the run."
  (:require
   [babashka.fs :as fs]
   [volley.e2e.support :as e2e]
   [volley.e2e.watch-support :as ws]
   [clojure.edn :as edn]
   [clojure.string :as str]
   [clojure.test :refer [deftest is testing]]))

(defn- notes [dir]
  (map #(edn/read-string (slurp (str (fs/path dir %)))) ["a.edn" "b.edn"]))

(defn- check-folders [dir cache]
  (let [ns (notes dir)
        root (str (fs/path cache "volley" "tmp"))]
    (is (= 2 (count (set (map :dir ns)))) "one folder per worker")
    (is (every? #(str/starts-with? (:dir %) root) ns))
    (is (every? #(= (:dir %) (:child %)) ns) "TMPDIR says the same to child processes")
    (is (= [] (map str (fs/list-dir root))) "nothing is left")))

(deftest each-worker-has-its-own-folder-deleted-after-the-run
  (doseq [runtime ["bb" "jvm"]]
    (testing runtime
      (fs/with-temp-dir [cache {}]
        (let [dir (e2e/copy-project "worker-tmp" {"deps.edn" "{:paths [\"test\"]}"})
              {:keys [exit out err]} (e2e/volley dir ["--runtime" runtime]
                                                 {:env {"XDG_CACHE_HOME" (str cache)}})]
          (is (= 0 exit) (str out err))
          (check-folders dir cache))))))

(deftest watch-mode-removes-the-folder-when-it-quits
  (fs/with-temp-dir [cache {}]
    (let [dir (e2e/copy-project "worker-tmp")
          w (ws/start! dir (ws/volley-command "--watch") {"XDG_CACHE_HOME" (str cache)})]
      (try
        (ws/await-run! w 1)
        (is (every? #(not (fs/exists? (:dir %))) (notes dir)) "a worker's folder goes with the worker")
        (finally (ws/stop! w))))))
