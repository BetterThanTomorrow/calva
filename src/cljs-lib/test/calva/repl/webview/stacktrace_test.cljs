(ns calva.repl.webview.stacktrace-test
  (:require
   [calva.repl.webview.stacktrace :as sut]
   [calva.repl.webview.stacktrace-fixtures :as fixtures]
   [cljs.test :refer-macros [deftest is]]
   [clojure.string :as str]))

(def runtime-causes (mapv sut/cause-data fixtures/runtime-chain))

(deftest cause-data
  (let [[outer _ root] runtime-causes
        [first-frame] (:stacktrace outer)]
    (is (= ["clojure.lang.ExceptionInfo" "clojure.lang.ExceptionInfo" "java.lang.NumberFormatException"]
           (map :class runtime-causes))
        "Keeps the causes, outermost first")
    (is (nil? (:phase outer))
        "bencode's empty list for nil becomes nil")
    (is (= #{"project" "clj"} (:flags first-frame))
        "Flags become a set")
    (is (nil? (:file-url (some #(when (contains? (:flags %) "repl") %) (:stacktrace outer))))
        "A frame without source gets a nil file-url")
    (is (nil? (:file-url (first (:stacktrace (sut/cause-data {:class "x" :stacktrace [{:file-url "" :flags []}]})))))
        "So does the empty file-url older cider-nrepl versions send")
    (is (= {} (:location outer))
        "An empty location map stays a map")
    (is (not-any? #(contains? % :id) runtime-causes)
        "The nREPL message id is dropped")
    (is (= "For input string: \"abc\"" (:message root)))))

(deftest cause-data-color-codes
  (is (= {:class "x" :message "expected 1" :data "{:actual 2}" :stacktrace []}
         (sut/cause-data {:class "x"
                          :message "expected \u001b[33m1\u001b[0m"
                          :data "{:actual \u001b[1;31m2\u001b[m}"
                          :stacktrace []}))
      "The message and the ex-data read without the terminal's color codes")
  (is (= {:class "x" :message nil :stacktrace []}
         (sut/cause-data {:class "x" :message [] :stacktrace []}))
      "A cause without them is as it was"))

(deftest error-entry
  (let [entry (sut/error-entry {:id "e1"
                                :error/text "Execution error"
                                :error/category "evalErr"
                                :error/causes runtime-causes})]
    (is (= "e1" (:error/id entry)))
    (is (false? (:error/unfolded? entry))
        "Starts folded")
    (is (= #{2} (:error/unfolded-causes entry))
        "The root cause shows its frames, the others have theirs folded")
    (is (true? (:error/unfolded? (sut/error-entry {:id "e2"
                                                   :error/causes runtime-causes
                                                   :error/unfolded? true})))
        "Can start unfolded")))

(deftest unfoldable?
  (is (true? (sut/unfoldable? runtime-causes)))
  (is (true? (sut/unfoldable? [{:class "cljs.core/ExceptionInfo" :data "{:a 1}" :stacktrace []}]))
      "Ex-data without frames")
  (is (false? (sut/unfoldable? [{:class "Error" :stacktrace []}])))
  (is (false? (sut/unfoldable? nil))))

(deftest has-frames?
  (is (true? (sut/has-frames? runtime-causes)))
  (is (false? (sut/has-frames? [{:class "clojure.lang.ExceptionInfo" :stacktrace []}]))
      "A cause without frames, as from ClojureScript")
  (is (false? (sut/has-frames? nil))))

(deftest toggling
  (let [entry (sut/error-entry {:id "e1" :error/causes runtime-causes})]
    (is (true? (:error/unfolded? (sut/toggle-unfolded entry))))
    (is (false? (:error/unfolded? (-> entry sut/toggle-unfolded sut/toggle-unfolded))))
    (is (= #{0 2} (:error/unfolded-causes (sut/toggle-cause entry 0))))
    (is (= #{} (:error/unfolded-causes (sut/toggle-cause entry 2))))))

(deftest frame-parts
  (let [[clj-frame _ repl-frame java-frame] (:stacktrace (first runtime-causes))]
    (is (= {:frame/location "core.clj:16"
            :frame/qualifier "myproj.core"
            :frame/name "start!"
            :frame/file-url "file:/Users/me/myproj/src/myproj/core.clj"
            :frame/line 16
            :frame/java? false}
           (sut/frame-parts clj-frame))
        "A Clojure frame shows its namespace and function, and links to its file")
    (is (= {:frame/location "Compiler.java:7757"
            :frame/qualifier "clojure.lang.Compiler"
            :frame/name "eval"
            :frame/file-url nil
            :frame/line 7757
            :frame/java? true}
           (sut/frame-parts java-frame))
        "A Java frame shows its class and method")
    (is (nil? (:frame/file-url (sut/frame-parts repl-frame)))
        "A REPL frame has no file to open")))

(deftest cause-heading
  (let [[outer] runtime-causes]
    (is (= "clojure.lang.ExceptionInfo: Could not start" (sut/cause-heading outer)))
    (is (= "clojure.lang.ExceptionInfo: No message"
           (sut/cause-heading {:class "clojure.lang.ExceptionInfo" :message nil}))
        "A cause without a message says so")))

(def outer-frames (:stacktrace (first runtime-causes)))

(deftest frame-filtering
  (let [entry (sut/error-entry {:id "e1" :error/causes runtime-causes})]
    (is (= :filtered (:error/frame-filter entry))
        "A new error shows the filtered frames")
    (is (= #{"tooling" "dup"} (:error/hidden-flags entry))
        "A new error hides tooling and duplicate frames")
    (is (= [#{"project" "clj"} #{"repl" "clj"}]
           (map :flags (sut/visible-frames entry outer-frames)))
        "Tooling and duplicate frames are hidden")
    (is (= 3 (sut/hidden-count entry outer-frames)))
    (is (= outer-frames (sut/visible-frames (assoc entry :error/frame-filter :all) outer-frames))
        "All frames shows every frame")
    (is (= [#{"project" "clj"} #{"dup" "project" "clj"}]
           (map :flags (sut/visible-frames (assoc entry :error/frame-filter :project) outer-frames)))
        "Project only shows the project's frames, duplicates included")
    (is (= [#{"project" "clj"} #{"repl" "clj"} #{"tooling" "java"} #{"dependency" "tooling" "clj"}]
           (map :flags (sut/visible-frames (sut/toggle-flag entry "tooling") outer-frames)))
        "Turning a filter off shows its frames again")
    (is (= [#{"project" "clj"}]
           (map :flags (sut/visible-frames (sut/toggle-flag entry "repl") outer-frames)))
        "Turning a filter on hides its frames")))

(def compile-causes (mapv sut/cause-data fixtures/compile-unresolved))

(deftest compile-errors
  (is (= {:location/label "NO_SOURCE_PATH:1:1"
          :location/file-url nil
          :location/line 1
          :location/column 1}
         (sut/compile-location compile-causes))
      "A compile error at the REPL has a location without a file")
  (is (= {:location/label "src/myproj/broken.clj:3:5"
          :location/file-url "file:/Users/me/myproj/src/myproj/broken.clj"
          :location/line 3
          :location/column 5}
         (sut/compile-location [{:phase "compilation" :path "src/myproj/broken.clj" :file "/Users/me/myproj/src/myproj/broken.clj"
                                 :file-url "file:/Users/me/myproj/src/myproj/broken.clj" :line 3 :column 5}]))
      "A compile error in a file links to the file")
  (is (nil? (sut/compile-location runtime-causes))
      "A runtime error has no compile location")
  (is (= #{} (:error/unfolded-causes (sut/error-entry {:id "e1" :error/causes compile-causes})))
      "A compile error's frames start folded, since they are all tooling"))

(deftest java-frames
  (let [java-frame (some #(when (= "java" (:type %)) %) outer-frames)]
    (is (true? (:frame/java? (sut/frame-parts java-frame))))
    (is (false? (:frame/java? (sut/frame-parts (first outer-frames)))))))

(deftest session-key
  (is (= "clj" (:error/session-key (sut/error-entry {:id "e1"
                                                    :error/causes runtime-causes
                                                    :meta {:meta/repl-session-key "clj"}})))
      "The error remembers its session, for looking up Java sources"))

(deftest error-text
  (let [error (sut/error-entry {:id "e1" :error/text "Execution error" :error/causes runtime-causes})]
    (is (= ["Execution error"
            "clojure.lang.ExceptionInfo: Could not start"
            "{:service :web, :opts {:a 1, :b 2, :c 3, :d 4, :e 5, ...}}"
            "  myproj.core/start! (core.clj:16)"
            "  user/eval9095 (NO_SOURCE_FILE:1)"
            "Caused by: clojure.lang.ExceptionInfo: Bad config"
            "{:config {:port \"abc\"}, :step :load-config}"
            "  myproj.core/load-config (core.clj:10)"
            "  user/eval9095 (NO_SOURCE_FILE:1)"
            "Caused by: java.lang.NumberFormatException: For input string: \"abc\""
            "  java.lang.NumberFormatException/forInputString (NumberFormatException.java:67)"
            "  myproj.core/parse-port (core.clj:4)"
            "  user/eval9095 (NO_SOURCE_FILE:1)"]
           (str/split-lines (sut/filtered-text error)))
        "Filtered: every cause with its ex-data and the frames the filter shows")
    (is (= (sut/filtered-text error)
           (sut/filtered-text (sut/toggle-cause (sut/toggle-unfolded error) 0)))
        "Folding doesn't change what is copied")
    (let [project-frames (->> (sut/filtered-text (assoc error :error/frame-filter :project))
                              str/split-lines
                              (filter #(str/starts-with? % "  ")))]
      (is (= 5 (count project-frames))
          "Project only copies the five project frames")
      (is (every? #(str/starts-with? % "  myproj.core/") project-frames)
          "and no other frames"))
    (is (= 22 (count (str/split-lines (sut/filtered-text (assoc error :error/frame-filter :all)))))
        "All frames copies the whole stacktrace: the text, three causes, two ex-data and all 16 frames")))
