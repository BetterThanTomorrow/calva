(ns calva.repl.input.config
  "Reads what the REPL Inputs depend on from VS Code: the settings, the keys VS Code resolved for the
   keybindings, the history, and the code of the latest evaluations."
  (:require
   [calva.repl.input.brackets :as brackets]
   [calva.repl.input.chord-starts :as chord-starts]
   [calva.repl.input.command-keys :as command-keys]
   [calva.repl.input.completion :as completion]
   [calva.util :as util]
   [clojure.set :as set]
   ["fs" :as fs]
   ["jsonc-parser" :as jsonc]
   ["path" :as path]))

(defn current-setting
  []
  (when-let [vscode @util/vscode]
    (js->clj (.. ^js vscode -workspace (getConfiguration "calva") (get "outputViews.replInput")))))

(def ^:private editing-settings
  {"editor.multiCursorModifier" :multi-cursor-modifier
   "editor.wordSeparators" :word-separators})

(def clojure-settings
  "The settings read for Clojure, since they can be set per language."
  (concat brackets/close-settings (keys editing-settings) completion/settings))

(defn editor-settings
  [settings]
  (merge (brackets/editor-settings settings)
         (set/rename-keys (select-keys settings (keys editing-settings)) editing-settings)
         {:completion (completion/editor-settings settings)}))

(defn read-settings
  "The settings that the parsed `keybindings`, the brackets and the editing depend on, as a map from setting
   keys to values."
  [keybindings]
  (let [workspace (.-workspace ^js @util/vscode)
        read (fn [^js config ks]
               (into {} (map (fn [k] [k (js->clj (.get config k))])) ks))]
    (merge (read (.getConfiguration workspace)
                 (concat (command-keys/setting-keys keybindings)
                         brackets/highlight-settings))
           (read (.getConfiguration workspace js/undefined #js {:languageId "clojure"})
                 clojure-settings))))

(def ^:private resolved-keybindings-uri "vscode://defaultsettings/keybindings.json")

(defn- platform
  []
  (case js/process.platform
    "darwin" "mac"
    "win32" "win"
    "linux"))

(defn- read-resolved-keybindings+
  "Returns a promise of VS Code's default keybindings, those of the extensions too, with their keys resolved
   for the current keyboard layout, or of nil when they can't be read."
  []
  (let [^js vscode @util/vscode]
    (-> (.. vscode -workspace (openTextDocument (.. vscode -Uri (parse resolved-keybindings-uri))))
        (.then (fn [^js doc]
                 (js->clj (jsonc/parse (.getText doc)) :keywordize-keys true)))
        (.catch (constantly nil)))))

(defn keybindings-path
  "Returns the path of the user's keybindings.json in the `user-dir` folder, for the profile that `storage`,
   VS Code's storage.json, associates with the workspace `workspace-key`. A profile's id is the last part of
   its location. The default profile's file when there is no such profile, or it uses the default profile's
   keybindings."
  [user-dir storage workspace-key]
  (let [profile-id (get-in storage ["profileAssociations" "workspaces" workspace-key])
        profile (some #(when (= profile-id (some-> (get % "location") path/basename)) %)
                      (get storage "userDataProfiles"))]
    (if (and profile (not (get-in profile ["useDefaultFlags" "keybindings"])))
      (path/join user-dir "profiles" (get profile "location") "keybindings.json")
      (path/join user-dir "keybindings.json"))))

(defn- read-jsonc+
  "Returns a promise of the JSONC file at `file-path` as Clojure data, or of nil when it can't be read."
  [file-path]
  (-> (.readFile (.-promises fs) file-path "utf8")
      (.then #(js->clj (jsonc/parse %)))
      (.catch (constantly nil))))

(defn- workspace-key
  "The workspace's URI as VS Code's storage.json keys it: the workspace file's, or the folder's."
  []
  (let [^js workspace (.-workspace ^js @util/vscode)
        ^js folder (some-> (.-workspaceFolders workspace) first)]
    (str (or (.-workspaceFile workspace)
             (some-> folder .-uri)))))

(defn read-user-keybindings+
  "Returns a promise of the entries of the user's keybindings.json, or of none when it can't be read. The
   user's folder is two levels up from Calva's global storage, which is the default profile's. Entries that
   aren't objects are left out, as VS Code leaves them out."
  [^js vscode-context]
  (let [user-dir (path/resolve (.. vscode-context -globalStorageUri -fsPath) ".." "..")]
    (-> (read-jsonc+ (path/join user-dir "globalStorage" "storage.json"))
        (.then #(read-jsonc+ (keybindings-path user-dir % (workspace-key))))
        (.then #(if (sequential? %)
                  (into [] (comp (filter map?) (map (fn [entry] (update-keys entry keyword)))) %)
                  [])))))

(defn- manifest-keybindings
  "Returns the keybindings in Calva's manifest."
  [^js vscode-context]
  (js->clj (.. vscode-context -extension -packageJSON -contributes -keybindings) :keywordize-keys true))

(defn output-views-custom-keybindings+
  "Returns a promise of the user's keybindings of commands the Output views handle, as
   `command-keys/output-views-custom-keybindings` returns them."
  [^js vscode-context]
  (.then (read-user-keybindings+ vscode-context)
         #(command-keys/output-views-custom-keybindings (manifest-keybindings vscode-context) %)))

(defn- manifest-commands
  "Returns the commands of Calva's manifest, those it lists and those it binds."
  [^js vscode-context manifest]
  (into (set (map :command manifest))
        (map #(.-command ^js %))
        (.. vscode-context -extension -packageJSON -contributes -commands)))

(defn read-keybindings+
  "Returns a promise of the keybindings, with the user's own applied: `:repl-input/keybindings`, Calva's,
   parsed, and `:repl-input/chord-keybindings`, those that decide which keys start a chord. When VS Code's
   resolved keybindings can't be read, the defaults are the manifest's, with the keys for the platform."
  [^js vscode-context]
  (let [manifest (manifest-keybindings vscode-context)
        for-platform (command-keys/platform-keybindings manifest (platform))]
    (-> (js/Promise.all #js [(read-resolved-keybindings+) (read-user-keybindings+ vscode-context)])
        (.then (fn [[resolved user]]
                 (let [calva-keybindings (or (seq (command-keys/calva-keybindings manifest resolved)) for-platform)]
                   {:repl-input/keybindings
                    (command-keys/parsed (command-keys/with-user-keybindings
                                           calva-keybindings (manifest-commands vscode-context manifest) user))
                    :repl-input/chord-keybindings
                    (chord-starts/by-first-key (command-keys/with-user-keybindings
                                                 (or (seq resolved) for-platform) (constantly true) user))}))))))

(def history-key "calva.replInput.history")

(defn history
  "Returns the history as `workspaceState` keeps it."
  []
  (when-let [vscode-context @util/vscode-context]
    (js->clj (.. ^js vscode-context -workspaceState (get history-key #js [])) :keywordize-keys true)))

(defn store-history!
  [stored]
  (some-> ^js @util/vscode-context .-workspaceState (.update history-key (clj->js stored))))

(def evaluated-code-key "calva.replInput.evaluatedCode")

(defn evaluated-code
  "Returns the code the latest REPL Input evaluations kept, as `workspaceState` keeps it."
  []
  (when-let [vscode-context @util/vscode-context]
    (js->clj (.. ^js vscode-context -workspaceState (get evaluated-code-key #js [])) :keywordize-keys true)))

(defn store-evaluated-code!
  [stored]
  (some-> ^js @util/vscode-context .-workspaceState (.update evaluated-code-key (clj->js stored))))
