(ns wt.b-test
  "Notes where its worker's temporary folder is, and leaves a file there."
  (:require
   [clojure.java.io :as io]
   [clojure.java.shell :as shell]
   [clojure.test :refer [deftest is]]))

(deftest notes-the-folder
  (let [dir (System/getProperty "java.io.tmpdir")]
    (is (empty? (.list (io/file dir))))
    (java.io.File/createTempFile "left" "")
    (is (= ["left"] (map #(subs % 0 4) (.list (io/file dir)))))
    (spit "b.edn" (pr-str {:dir dir
                          :child (:out (shell/sh "sh" "-c" "printf %s \"$TMPDIR\""))}))
    ;; long enough that both workers run at once
    (Thread/sleep 500)))
