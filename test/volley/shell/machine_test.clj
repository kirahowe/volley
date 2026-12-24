(ns volley.shell.machine-test
  "What runs on one machine share. A lock belongs to a process, so each
  test plays the other run in a process of its own."
  (:require
   [babashka.fs :as fs]
   [babashka.process :as p]
   [volley.e2e.support :as e2e]
   [volley.shell.machine :as machine]
   [clojure.edn :as edn]
   [clojure.test :refer [deftest is testing]]))

(def ^:private in-another-process
  "Makes a temporary folder with a file in it, prints its path, and exits
  when its stdin closes, without removing the folder."
  '(do (require '[volley.shell.machine :as machine])
       (let [{:keys [dir]} (machine/make-tmp!)]
         (spit (str dir "/left") "")
         (prn dir)
         (flush)
         (slurp *in*))))

(defn- start-run!
  "Another run, with `cache` as its cache directory. Returns `{:proc :dir}`
  once it has its folder."
  [cache]
  (let [proc (p/process ["bb" "-cp" e2e/volley-src "-e" (pr-str in-another-process)]
                        {:extra-env {"XDG_CACHE_HOME" cache} :err :inherit})]
    {:proc proc
     :dir (edn/read-string (.readLine (java.io.BufferedReader. (java.io.InputStreamReader. (:out proc)))))}))

(defn- end-run! [{:keys [proc]}]
  (.close ^java.io.Closeable (:in proc))
  (deref proc))

(deftest a-new-run-removes-the-folders-of-dead-runs-only
  (fs/with-temp-dir [tmp {}]
    (let [dead (start-run! (str tmp))
          _ (end-run! dead)
          live (start-run! (str tmp))]
      (try
        (is (not (fs/exists? (:dir dead))) "the second run cleared the first one's")
        (let [third (start-run! (str tmp))]
          (end-run! third)
          (is (fs/exists? (fs/path (:dir live) "left")) "a run in progress keeps its folder"))
        (finally (end-run! live))))))

(deftest delete-tree-takes-read-only-files-and-spares-what-links-point-to
  (fs/with-temp-dir [tmp {}]
    (let [dir (fs/create-dirs (fs/path tmp "dir" "sub"))
          kept (fs/create-dirs (fs/path tmp "kept"))]
      (spit (str (fs/path kept "f")) "")
      (spit (str (fs/path dir "f")) "")
      (fs/create-sym-link (fs/path dir "link") kept)
      (fs/set-posix-file-permissions (fs/path dir "f") "r--r--r--")
      (fs/set-posix-file-permissions dir "r-xr-xr-x")
      (machine/delete-tree! (fs/path tmp "dir"))
      (is (not (fs/exists? (fs/path tmp "dir"))))
      (testing "links are removed, not followed"
        (is (fs/exists? (fs/path kept "f")))))))
