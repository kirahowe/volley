(ns volley.e2e.shared-workers-test
  "`--shared-workers N`: at most N workers at once over every run that sets
  it. The runs are real processes, and share a cache directory of their own
  in place of the machine's."
  (:require
   [babashka.fs :as fs]
   [babashka.process :as p]
   [volley.e2e.support :as e2e]
   [volley.e2e.watch-support :as ws]
   [clojure.edn :as edn]
   [clojure.string :as str]
   [clojure.test :refer [deftest is testing]]))

(defn- test-file
  "Namespace `n`, whose one test notes in `log-dir` when it ran."
  [log-dir n]
  (str (pr-str (list 'ns (symbol (str n "-test")) '(:require [clojure.test :refer [deftest is]]))) "\n"
       (pr-str (list 'deftest 'waits
                     (list 'let '[start (System/currentTimeMillis)]
                           '(Thread/sleep 300)
                           (list 'spit (list 'str log-dir "/" '(random-uuid) ".edn")
                                 '(pr-str [start (System/currentTimeMillis)]))
                           '(is true))))))

(defn- project [log-dir nses]
  (e2e/copy-project nil (into {} (map (fn [n] [(str "test/" n "_test.clj") (test-file (str log-dir) n)])) nses)))

(defn- most-at-once
  "The most tests that ran at the same moment."
  [log-dir]
  (let [spans (map #(edn/read-string (slurp (str %))) (fs/glob log-dir "*.edn"))]
    (apply max (for [[at _] spans] (count (filter (fn [[from to]] (<= from at (dec to))) spans))))))

(def ^:private hold-slots
  "Holds every slot there is until its stdin closes."
  '(do (require '[volley.shell.machine :as machine])
       (let [[request event] (machine/poll-slots! (machine/request-slots {:limit 2 :want 2 :now 0}) 0)]
         (prn (:event event))
         (flush)
         (slurp *in*)
         (machine/release-slots! request))))

(defn- await-output [{:keys [out]} text]
  (loop [n 0]
    (cond (str/includes? @out text) true
          (> n 600) false
          :else (do (Thread/sleep 50) (recur (inc n))))))

(deftest runs-side-by-side-stay-under-the-cap
  (fs/with-temp-dir [tmp {}]
    (let [logs (str (fs/create-dirs (fs/path tmp "logs")))
          env {"XDG_CACHE_HOME" (str (fs/path tmp "cache"))}
          runs (mapv (fn [nses]
                       (let [dir (project logs nses)]
                         (future (e2e/volley dir ["--shared-workers" "3"] {:env env}))))
                     [["a" "b" "c" "d"] ["e" "f" "g" "h"] ["i" "j"]])]
      (doseq [r runs] (is (= 0 (:exit @r)) (str (:out @r) (:err @r))))
      (is (= 10 (count (fs/glob logs "*.edn"))))
      (is (<= 1 (most-at-once logs) 3)))))

(deftest a-run-waits-for-slots-other-runs-hold-and-then-starts
  (fs/with-temp-dir [tmp {}]
    (let [logs (str (fs/create-dirs (fs/path tmp "logs")))
          env {"XDG_CACHE_HOME" (str (fs/path tmp "cache"))}
          holder (p/process ["bb" "-cp" e2e/volley-src "-e" (pr-str hold-slots)] {:extra-env env :err :inherit})
          _ (is (= ":slots/granted" (.readLine (java.io.BufferedReader. (java.io.InputStreamReader. (:out holder))))))
          w (ws/start! (project logs ["a" "b"]) (ws/volley-command "--shared-workers" "2") env)]
      (try
        (is (await-output w "Waiting for 1 of the machine's 2 shared workers"))
        (Thread/sleep 1000)
        (is (= 0 (count (fs/glob logs "*.edn"))) "nothing runs while it waits")
        (finally (.close ^java.io.Closeable (:in holder))))
      (is (= 0 (:exit (deref (:proc w) 30000 {:exit :timeout}))))
      (testing "it says how long it waited"
        (is (re-find #"Starting with 2 workers after waiting \d" @(:out w)))
        (is (await-output w "PASSED 2 tests in "))))))

(deftest watch-mode-gives-its-slots-back-after-each-run
  (fs/with-temp-dir [tmp {}]
    (let [logs (str (fs/create-dirs (fs/path tmp "logs")))
          dir (project logs ["a"])
          w (ws/start! dir (ws/volley-command "--watch" "--shared-workers" "1")
                       {"XDG_CACHE_HOME" (str (fs/path tmp "cache"))})]
      (try
        (ws/await-run! w 1)
        ;; one that kept its slot could not get it again
        (ws/write! dir "test/a_test.clj" (str (test-file logs "a") "\n"))
        (is (not (str/includes? (ws/await-run! w 2) "Waiting for 1 of")))
        (finally (ws/stop! w))))))
