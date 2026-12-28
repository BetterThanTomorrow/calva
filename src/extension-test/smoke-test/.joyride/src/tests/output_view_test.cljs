(ns tests.output-view-test
  (:require [cljs.test :refer [is testing]]
            [clojure.string :as string]
            [joyride.core :as joyride]
            [promesa.core :as p]
            ["fs" :as fs]
            ["path" :as path]
            ["vscode" :as vscode]
            [macros :refer [deftest-async]]))

;; What Calva logs when the Output View's page tells that it has loaded, and that its REPL Input has mounted.
(def ^:private page-loaded "output-view page loaded")

(def ^:private repl-input-mounted "REPL Input mounted in output-view")

(defn- wait-for+
  "Resolves with the value of `f` once it is truthy, and rejects when `timeout-ms` passed before that."
  [what timeout-ms f]
  (let [started (js/Date.now)]
    (p/create
     (fn [resolve reject]
       (letfn [(check []
                 (if-let [v (f)]
                   (resolve v)
                   (if (< timeout-ms (- (js/Date.now) started))
                     (reject (js/Error. (str "Timed out waiting for " what)))
                     (js/setTimeout check 100))))]
         (check))))))

(defn- output-view-tab
  []
  (->> (.-all vscode/window.tabGroups)
       (mapcat #(.-tabs %))
       (some #(when (some-> % .-input .-viewType (.includes "calva.output-view")) %))))

(defn- extension-logs-path
  "Returns the path of the folder where the window's extensions have their log folders."
  []
  (path/dirname (.. (joyride/extension-context) -logUri -fsPath)))

(defn- calva-log-path
  []
  (path/join (extension-logs-path) "betterthantomorrow.calva" "Calva Log.log"))

(defn- calva-log
  "Returns the text of Calva's log, or an empty text when there is no log."
  []
  (let [log-path (calva-log-path)]
    (if (fs/existsSync log-path)
      (fs/readFileSync log-path "utf8")
      "")))

(defn- logged-since?
  "True when Calva's log has `message` after its first `position` characters."
  [position message]
  (string/includes? (subs (calva-log) position) message))

(defn- renderer-log-path
  "Returns the path of the window's renderer log, next to the folder with the extensions' log folders."
  []
  (path/join (path/dirname (extension-logs-path)) "renderer.log"))

(defn- renderer-log-entries
  "Returns the last `n` entries of the renderer log that are errors or mention webviews. An entry is a
   timestamped line and the lines that follow it, of which it keeps the first few."
  [n]
  (let [log-path (renderer-log-path)]
    (when (fs/existsSync log-path)
      (->> (string/split-lines (fs/readFileSync log-path "utf8"))
           (reduce (fn [entries line]
                     (if (or (empty? entries) (re-find #"^\d{4}-\d{2}-\d{2} " line))
                       (conj entries [line])
                       (update entries (dec (count entries)) conj line)))
                   [])
           (filter #(re-find #"(?i)webview|\[error\]" (string/join "\n" %)))
           (take-last n)
           (map #(string/join "\n" (take 6 %)))))))

(defn- print-diagnosis!
  "Prints what the window shows when Calva hasn't logged `message`: the Output View tab, the setting, the end of
   Calva's log, and the renderer log's webview and error entries."
  [message]
  (let [setting (.get (vscode/workspace.getConfiguration "calva") "outputViews.replInput")
        lines (concat [""
                       (str "Calva didn't log: " message)
                       (str "Output View tab: " (or (some-> (output-view-tab) .-label) "none"))
                       (str "calva.outputViews.replInput: " (js/JSON.stringify setting))
                       (str "The end of " (calva-log-path) ":")]
                      (if (fs/existsSync (calva-log-path))
                        (take-last 10 (string/split-lines (calva-log)))
                        ["(no such file)"])
                      [(str "Webview and error entries in " (renderer-log-path) ":")]
                      (or (seq (renderer-log-entries 10)) ["(none)"])
                      [""])]
    (js/process.stdout.write (string/join "\n" lines))))

(defn- wait-for-log+
  "Resolves once Calva has logged `message` after `position`. Prints the diagnosis when that takes too long."
  [position message]
  (-> (wait-for+ (str "Calva to log: " message) 30000 #(logged-since? position message))
      (p/catch (fn [error]
                 (print-diagnosis! message)
                 (p/rejected error)))))

(defn- set-repl-input+
  "Sets the REPL Input setting, and resolves once the extension host reads the new value. That can be after
   the update has resolved, and Calva builds the Output View's page from the value it reads."
  [setting]
  (let [config #(vscode/workspace.getConfiguration "calva")
        expected (js->clj setting)]
    (p/do (.update (config) "outputViews.replInput" setting vscode/ConfigurationTarget.Global)
          (wait-for+ "the extension host to read the REPL Input setting" 10000
                     #(= expected (js->clj (.-globalValue (.inspect (config) "outputViews.replInput"))))))))

(defn- open-output-view+
  []
  (p/do (vscode/commands.executeCommand "calva.showReplOutputView")
        (wait-for+ "the Output View tab" 10000 output-view-tab)))

(defn- close-output-view+
  []
  (p/do (some-> (output-view-tab) vscode/window.tabGroups.close)
        (wait-for+ "the Output View to close" 10000 #(not (output-view-tab)))))

(def ^:private off-hold-ms
  "How long the test holds the Output View open after its page has loaded with the REPL Input off, before it
   checks that nothing mounted."
  5000)

(deftest-async output-view-repl-input
  (-> (p/do
        (set-repl-input+ #js {"output-view" false "output-sidebar" false})
        (p/let [position (count (calva-log))
                tab (open-output-view+)
                _ (wait-for-log+ position page-loaded)
                _ (p/delay off-hold-ms)]
          (testing "With the REPL Input off"
            (is (= "REPL Output" (.-label tab))
                "The Output View opens")
            (is (not (logged-since? position repl-input-mounted))
                "No REPL Input mounts")))
        (close-output-view+)
        (set-repl-input+ #js {"output-view" true "output-sidebar" false})
        (p/let [position (count (calva-log))
                tab (open-output-view+)
                mounted? (wait-for-log+ position repl-input-mounted)]
          (testing "With the REPL Input on"
            (is (= "REPL" (.-label tab))
                "The Output View opens")
            (is mounted?
                "The REPL Input mounts in the Output View"))))
      (p/handle (fn [result error]
                  (p/do (close-output-view+)
                        (set-repl-input+ js/undefined)
                        (if error (p/rejected error) result))))))
