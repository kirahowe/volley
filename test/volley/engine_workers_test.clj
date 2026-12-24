(ns volley.engine-workers-test
  "Properties of the engine's loop about workers: their ids, events of
  workers from an earlier run, configuration, fail-fast and the hooks
  that run in the parent. Split from `volley.engine-test` so the two run
  side by side."
  (:require
   [volley.engine :as engine]
   [volley.gen.engine :as ge]
   [volley.run-state :as rs]
   [clojure.string :as str]
   [clojure.test :refer [deftest is]]
   [clojure.test.check.clojure-test :refer [defspec]]
   [clojure.test.check.properties :as prop]))

(def ^:private runs 150)
(def ^:private max-steps 4000)

(defn- printed-lines [world]
  (into [] (comp (filter #(= :print (:effect %))) (mapcat :lines) (mapcat str/split-lines))
        (:output world)))

(defspec worker-ids-start-at-the-first-id-and-are-never-reused runs
  (prop/for-all [w ge/gen-world]
    (let [{:keys [world state]} (ge/simulate w max-steps)
          ids (:spawned world)
          first-id (get-in w [:opts :first-worker-id])]
      (and (every? #(>= % first-id) ids)
           (apply distinct? -1 ids)
           (= (engine/next-worker-id state) (+ first-id (count ids)))))))

(defspec events-of-workers-from-an-earlier-run-are-dropped runs
  (prop/for-all [w ge/gen-world]
    (let [{:keys [world state]} (ge/simulate w max-steps)
          run (:run state)]
      (and (not (contains? (:namespaces run) ge/stale-ns))
           (= (:exit world) (rs/exit-code run))
           (not-any? #(str/includes? % (str ge/stale-ns)) (printed-lines world))))))

(defspec fail-fast-counts-the-failures-of-one-namespace-only runs
  (prop/for-all [w ge/gen-world]
    (let [w (assoc-in w [:opts :fail-fast?] true)
          {:keys [world state]} (ge/simulate w max-steps)
          run (:run state)
          failing (->> (rs/failures run)
                       (remove #(#{:file-error :not-run} (:kind %)))
                       (map :ns)
                       set)
          interrupted (set (keys (rs/interrupted run)))]
      (and (<= (count failing) 1)
           (not-any? interrupted failing)
           (not-any? #(contains? (rs/not-run run) %) interrupted)
           (= (:exit world) (rs/exit-code run))))))

(defspec no-worker-starts-before-the-run-has-its-slots runs
  (prop/for-all [w ge/gen-world]
    (let [{:keys [world]} (ge/simulate w max-steps)]
      (empty? (:spawned-early world)))))

(defspec every-worker-is-configured-before-its-first-run runs
  (prop/for-all [w ge/gen-world]
    (let [{:keys [world]} (ge/simulate w max-steps)]
      (if (get-in w [:opts :configure])
        (= (seq (:spawned world)) (seq (:configured world)))
        (empty? (:configured world))))))

(defspec post-summary-hooks-run-once-before-the-exit runs
  (prop/for-all [w ge/gen-world]
    (let [{:keys [world]} (ge/simulate w max-steps)]
      (if (get-in w [:opts :post-summary])
        (and (:post-summary-before-exit? world)
             (= '[my/summary] (get-in world [:post-summary :hooks]))
             (vector? (get-in world [:post-summary :result :kaocha.result/tests])))
        (nil? (:post-summary world))))))

(deftest a-run-waiting-for-slots-says-so-and-does-not-count-the-wait
  (let [plan {:suites [{:id :unit :namespaces (for [n '[a-test b-test c-test]]
                                                {:ns n :select {:passes [] :ns-meta {}}})}]}
        feed (fn [[state _] input]
               (let [{:keys [state effects]} (engine/step state input)] [state effects]))
        start [(:state (engine/start (:state (engine/init plan {:workers 3 :await-slots? true
                                                                :reporter :ci :started-at 0}))))]
        waiting (feed start {:event :slots/waiting :need 2 :limit 4 :at 0})
        granted (feed waiting {:event :slots/granted :workers 2 :waited-ms 5000 :at 5000})]
    (is (= ["Waiting for 2 of the machine's 4 shared workers; other runs are using them."]
           (mapcat :lines (second waiting))))
    (is (= ["Starting with 2 workers after waiting 5.00s."] (mapcat :lines (second granted))))
    (is (= [1 2] (map :worker (filter #(= :spawn (:effect %)) (second granted)))))
    (is (= 100 (:wall-ms (rs/summary (:run (first (feed granted {:event :tick :at 5100})))))))))
