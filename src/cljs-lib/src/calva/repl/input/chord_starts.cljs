(ns calva.repl.input.chord-starts
  "Which keys start a chord, a keybinding of more than one key such as `cmd+k cmd+m`, while an Output view has
   the focus. VS Code takes the last of a key's keybindings whose when clause holds, and waits for the next
   key when that keybinding is a chord. Calva can't ask VS Code for its context, so some when clauses can't be
   known. A chord with such a clause doesn't count, and a single key does: at worst a chord's second key acts
   in the page too, but the page never cancels a key that VS Code doesn't take."
  (:require
   [calva.repl.input.command-keys :as command-keys]
   [calva.repl.input.focus :as focus]
   [calva.repl.input.when-clause :as when-clause]))

(def ^:private contexts-elsewhere
  "VS Code's context keys for the focus in other places than an Output view, and for what shows there."
  ["accessibleViewIsShown" "commentEditorFocused" "editorFocus" "editorHoverFocused" "editorTextFocus"
   "explorerViewletFocus" "filesExplorerFocus" "inChat" "inChatInput" "inDebugRepl" "inlineChatFocused"
   "inputFocus" "inQuickInput" "inQuickOpen" "inSearchEditor" "listFocus" "notebookCellListFocused"
   "notebookEditorFocused" "problemFocus" "searchInputBoxFocus" "searchViewletFocus" "suggestWidgetVisible"
   "terminalFocus" "terminalFocusInAny" "terminalTabsFocus" "textInputFocus"])

(def ^:private view-contexts
  "What VS Code's context says about the Output view that has the focus, by view id. The Output Sidebar can be
   moved between the side bars and the panel."
  {"output-view" {"activeWebviewPanelId" "calva.output-view"
                  "auxiliaryBarFocus" false
                  "focusedView" ""
                  "panelFocus" false
                  "sideBarFocus" false}
   "output-sidebar" {"focusedView" "calva.output-sidebar"}})

(defn context
  "Returns what is known of VS Code's context while a place in the Output view of `record` has the focus: the
   REPL Input or the printed code of `record`, by its `focused-context`, or the output, when that is nil."
  [state {:repl-input/keys [id] :as record} focused-context]
  (merge (zipmap (conj contexts-elsewhere focus/focused-context focus/printed-code-focused-context)
                 (repeat false))
         (view-contexts id)
         (command-keys/context state record focused-context)))

(defn by-first-key
  "Returns the `keybindings`, in VS Code's order, that decide which keys start a chord: by the first key, for
   the keys that start one, the keybindings that start with it, latest first, with their when clauses parsed."
  [keybindings]
  (->> (group-by (comp first :key-ids) (map #(assoc % :key-ids (command-keys/key-ids (:key %))) keybindings))
       (keep (fn [[first-key starting]]
               (when (some (comp next :key-ids) starting)
                 [first-key (mapv (fn [{:keys [key-ids] when-clause :when}]
                                    {:chord? (some? (next key-ids))
                                     :when-clause/expr (when-clause/parse when-clause)})
                                  (rseq starting))])))
       (into {})))

(defn- counts?
  [{:keys [chord?] :when-clause/keys [expr]} context]
  (let [holds? (when-clause/known-truth expr context)]
    (if (nil? holds?)
      (not chord?)
      holds?)))

(defn chord-starts
  "Returns the keys, as key ids, that start a chord in `context`, by the `chord-keybindings` that
   `by-first-key` returns."
  [chord-keybindings context]
  (into #{}
        (keep (fn [[first-key latest-first]]
                (when (:chord? (some #(when (counts? % context) %) latest-first))
                  first-key)))
        chord-keybindings))
