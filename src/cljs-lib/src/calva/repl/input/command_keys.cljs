(ns calva.repl.input.command-keys
  "The keys Calva's keybindings own while a REPL Input has focus. The REPL Input leaves those keys
   to VS Code, so a Calva command runs instead of CodeMirror's own handling of the key."
  (:require
   [calva.repl.input.when-clause :as when-clause]
   [calva.repl.webview.input.keys :as keys]
   [clojure.string :as string]))

(def ^:private context-settings
  {"calva:keybindingsEnabled" "calva.keybindingsEnabled"
   "paredit:keyMap" "calva.paredit.defaultKeyMap"})

(defn platform-keybindings
  "Returns the manifest's `keybindings` with the key for `platform` (`mac`, `win` or `linux`).
   For when VS Code's resolved keybindings can't be read."
  [keybindings platform]
  (keep (fn [binding]
          (when-let [k (or (get binding (keyword platform)) (:key binding))]
            (assoc binding :key k)))
        keybindings))

(defn calva-keybindings
  "Returns the entries of VS Code's resolved default keybindings that bind the commands the manifest's
   `keybindings` bind. Their keys are resolved for the keyboard layout."
  [keybindings resolved-keybindings]
  (let [commands (set (map :command keybindings))]
    (filterv (comp commands :command) resolved-keybindings)))

(defn key-ids
  "Returns the keys of `k`, a keybinding's key, in order, as key ids. A chord has several."
  [k]
  (mapv keys/key-id (string/split (string/trim k) #"\s+")))

(defn- removal?
  "True for a keybinding of `-<command>`, which removes keybindings of the command."
  [{:keys [command]}]
  (string/starts-with? (str command) "-"))

(defn- removes?
  "True when the user's keybinding `removal`, of `-<command>`, removes `binding`: one of the command, whose
   keys start with the removal's key when it has one."
  [{removal-key :key removal-command :command} {:keys [key command]}]
  (and (= removal-command (str "-" command))
       (cond
         (nil? removal-key) true
         (not (string? removal-key)) false
         (string/blank? removal-key) true
         :else (let [removal-ids (key-ids removal-key)]
                 (= removal-ids (take (count removal-ids) (key-ids key)))))))

(defn- parses?
  [when-clause]
  (or (nil? when-clause)
      (and (string? when-clause)
           (try (when-clause/parse when-clause) true
                (catch :default _ false)))))

(defn with-user-keybindings
  "Returns `keybindings` with the user's `user-keybindings`, as keybindings.json has them, applied: the ones
   with a key for a command that is one of the `commands`, a predicate, and a when clause that parses added,
   and the ones a `-<command>` entry removes left out, with those entries. Extensions can have such entries
   among the `keybindings` too."
  [keybindings commands user-keybindings]
  (let [removals (filter removal? (concat keybindings user-keybindings))
        removed? (fn [binding]
                   (or (removal? binding)
                       (some #(removes? % binding) removals)))
        addition? (fn [{:keys [key command] when-clause :when :as keybinding}]
                    (and (not (removal? keybinding))
                         (commands command)
                         (string? key)
                         (parses? when-clause)))]
    (into (filterv (complement removed?) keybindings)
          (comp (filter addition?)
                (map #(select-keys % [:key :command :when])))
          user-keybindings)))

(def ^:private output-views-context-keys
  ["calva:replInputFocused" "calva:printedCodeFocused"])

(defn- reaches-output-views?
  [when-clause]
  (some #(string/includes? when-clause %) output-views-context-keys))

(defn output-views-custom-keybindings
  "Returns the user's `user-keybindings` of commands the Output views handle, each with `:calva-when`, the when
   clause of the command's first binding in the `manifest` that has one of the Output views' context keys, and
   `:reaches-output-views?`, whether its own when clause has one of them too, or is left out. The when clauses
   are searched as text."
  [manifest user-keybindings]
  (let [calva-whens (into {}
                          (comp (filter (comp #(some-> % reaches-output-views?) :when))
                                (map (juxt :command :when)))
                          (reverse manifest))]
    (into []
          (comp (filter (fn [{:keys [key command]}]
                          (and (string? key)
                               (calva-whens command))))
                (map (fn [{:keys [command] when-clause :when :as keybinding}]
                       (assoc (select-keys keybinding [:key :command :when])
                              :calva-when (calva-whens command)
                              :reaches-output-views? (boolean (or (not (string? when-clause))
                                                                  (string/blank? when-clause)
                                                                  (reaches-output-views? when-clause)))))))
          user-keybindings)))

(defn parsed
  "Returns `keybindings` with their when clauses parsed."
  [keybindings]
  (mapv #(assoc % :when-clause/expr (when-clause/parse (:when %))) keybindings))

(defn setting-keys
  "The settings that the parsed `keybindings`' when clauses read, and the settings behind Calva's context keys."
  [keybindings]
  (into (set (vals context-settings))
        (comp (mapcat (comp when-clause/context-keys :when-clause/expr))
              (keep #(second (re-matches #"config\.(.+)" %))))
        keybindings))

(defn context
  "The context while the REPL Input of `record` has focus, or the printed code of `record` with the
   `focused-context` `calva:printedCodeFocused`, or neither when it is nil, under the `settings`, a map from
   setting keys to values, and while the REPL is `connected?`."
  ([state record]
   (context state record "calva:replInputFocused"))
  ([{:repl-input/keys [settings connected?]} {:repl-input/keys [cursor-contexts selections]} focused-context]
   (merge (update-keys settings #(str "config." %))
          (update-vals context-settings settings)
          cursor-contexts
          (when focused-context
            {focused-context true})
          {"calva:connected" (boolean connected?)
           "editorHasMultipleSelections" (< 1 (count selections))})))

(defn command-keys
  "Returns the first key of each of the parsed `keybindings` that hold in `context`."
  [keybindings context]
  (into #{}
        (keep (fn [{:keys [key] :when-clause/keys [expr]}]
                (when (when-clause/holds? expr context)
                  (first (string/split (string/trim key) #"\s+")))))
        keybindings))
