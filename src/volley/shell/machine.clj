(ns volley.shell.machine
  "What volley runs on one machine share, under `shared-dir`: temporary
  folders for workers, and the slots that cap how many workers run at once.
  File locks say which run a folder or a slot belongs to. The system
  releases a process's locks when it ends, however it ends, so a lock that
  can be taken belongs to a run that is gone. A process id cannot say that:
  ids are reused, and containers have their own.

  Portable: it loads on babashka and on the JVM."
  (:require
   [babashka.fs :as fs]
   [volley.runtime :as runtime]
   [clojure.string :as str]))

(set! *warn-on-reflection* true)

(defn shared-dir
  "`$XDG_CACHE_HOME/volley`, or `~/.cache/volley`."
  []
  (let [xdg (System/getenv "XDG_CACHE_HOME")]
    (str (if (str/blank? xdg)
           (fs/path (fs/home) ".cache" "volley")
           (fs/path xdg "volley")))))

(defn try-lock!
  "Lock the file at `path`, created when missing. Returns the open channel
  that holds the lock until it is closed, or nil when the lock is taken.
  Closing any channel on a file drops every lock this process has on it,
  so never call this for a file this process has locked."
  [path]
  (let [ch (.getChannel (java.io.RandomAccessFile. (str path) "rw"))]
    ;; tryLock throws when this same process holds the lock
    (if (try (.tryLock ch) (catch Exception _ nil))
      ch
      (do (.close ch) nil))))

(defn unlock! [ch]
  (.close ^java.nio.channels.FileChannel ch))

(defn delete-tree!
  "Delete `dir` and everything in it, read-only files too, without
  following links. Something may still be writing there, so a failure is
  not an error: what is left goes with the run's folder, or when a later
  run clears it."
  [dir]
  (try (fs/delete-tree dir {:force true}) (catch Exception _ nil))
  nil)

;; ---------------------------------------------------------------------------
;; Temporary folders

(defn- lock-path [dir] (str dir ".lock"))

(defn- remove-dead!
  "Remove the folders under `root` whose run is gone."
  [root]
  (doseq [dir (fs/list-dir root)
          :when (fs/directory? dir {:nofollow-links true})
          :let [lock (try-lock! (lock-path dir))]
          :when lock]
    (delete-tree! dir)
    ;; a folder that would not go keeps its lock file for the next run
    (when-not (fs/exists? dir) (fs/delete-if-exists (lock-path dir)))
    (unlock! lock)))

(defn make-tmp!
  "Make this run's temporary folder, after removing those of runs that
  are gone. Returns `{:dir path :lock channel}`; `remove-tmp!` ends it.
  Call it once per process."
  []
  (let [root (fs/path (shared-dir) "tmp")
        _ (fs/create-dirs root)
        _ (remove-dead! root)
        dir (str (fs/path root (str (System/currentTimeMillis) "-"
                                    (.pid (java.lang.ProcessHandle/current)))))
        ;; locked before it exists, so no other run can take it for a dead one
        lock (try-lock! (lock-path dir))]
    (fs/create-dirs dir)
    {:dir dir :lock lock}))

(defn remove-tmp!
  "Remove the folder `make-tmp!` made. Does nothing for nil, and is safe
  to call twice."
  [{:keys [dir lock]}]
  (when dir
    (delete-tree! dir)
    (when-not (fs/exists? dir) (fs/delete-if-exists (lock-path dir)))
    (unlock! lock)))

;; ---------------------------------------------------------------------------
;; Worker slots

(defn request-slots
  "A run's request for `want` of the machine's `limit` worker slots, as a
  value for `poll-slots!` and `release-slots!`. `now` is when it starts to
  wait."
  [{:keys [limit want now]}]
  {:limit limit :want want :need (runtime/needed-slots want)
   :since now :next-try now :told? false :held nil})

(defn- take-slots!
  "Lock up to `want` of `limit` slots. Returns the locks, or nil after
  giving them all back when fewer than `need` were free: two runs that
  each kept part of what the other needs would wait forever. The order is
  random, so runs that ask together try different slots first."
  [{:keys [limit want need]}]
  (let [dir (fs/path (shared-dir) "slots")
        _ (fs/create-dirs dir)
        held (reduce (fn [held i]
                       (if (= want (count held))
                         (reduced held)
                         (if-let [lock (try-lock! (fs/path dir (str i ".lock")))]
                           (conj held lock)
                           held)))
                     [] (shuffle (range limit)))]
    (if (>= (count held) need)
      held
      (run! unlock! held))))

(defn poll-slots!
  "Try to get the slots of `request` if it is still waiting and due for
  another try, every 300 to 700ms. Returns `[request event]`: the event for
  `volley.engine/step` is `:slots/granted` once, `:slots/waiting` after the
  first try that failed, and otherwise nil. `request` may be nil."
  [{:keys [need limit since next-try told? held] :as request} now]
  (if (or (nil? request) held (< now next-try))
    [request nil]
    (if-let [locks (take-slots! request)]
      [(assoc request :held locks)
       {:event :slots/granted :workers (count locks) :at now
        :waited-ms (if told? (- now since) 0)}]
      [(assoc request :told? true :next-try (+ now 300 (rand-int 400)))
       (when-not told? {:event :slots/waiting :need need :limit limit :at now})])))

(defn release-slots!
  "Give back the slots `request` holds, if any. Returns nil, the request
  of a run that is over."
  [request]
  (run! unlock! (:held request))
  nil)
