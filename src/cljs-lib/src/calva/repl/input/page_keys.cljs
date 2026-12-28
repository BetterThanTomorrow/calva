(ns calva.repl.input.page-keys
  "The keys that the page of an Output view leaves to VS Code, for each place in it that can have the focus: the
   REPL Input, printed code, and the output."
  (:require
   [calva.repl.input.chord-starts :as chord-starts]
   [calva.repl.input.command-keys :as command-keys]
   [calva.repl.input.completion :as completion]
   [calva.repl.input.focus :as focus]))

(defn- editor-keys
  "Returns `:keys`, the first keys of Calva's keybindings, and `:chords`, the keys that start a chord, while
   the editor of `record` with the context key `focused-context` has the focus."
  [{:repl-input/keys [keybindings chord-keybindings] :as state} record focused-context]
  {:keys (command-keys/command-keys keybindings (command-keys/context state record focused-context))
   :chords (chord-starts/chord-starts chord-keybindings (chord-starts/context state record focused-context))})

(defn repl-input-keys
  "Returns the keys for the REPL Input of `record`, with `:completion-list-keys`, the first keys of Calva's
   keybindings that hold while its completion list is open."
  [{:repl-input/keys [keybindings settings] :as state} record]
  (assoc (editor-keys state record focus/focused-context)
         :completion-list-keys (command-keys/command-keys keybindings
                                                          (merge (command-keys/context state record)
                                                                 (completion/contexts true settings)))))

(defn printed-code-keys
  "Returns the keys for the printed code of `record`."
  [state record]
  (editor-keys state record focus/printed-code-focused-context))

(defn output-chords-message
  "Returns the message that tells the page of the Output view `view-id` which keys start a chord while its
   output has the focus."
  [{:repl-input/keys [chord-keybindings] :as state} view-id]
  {:command/name "output-chords"
   :output/chords (chord-starts/chord-starts chord-keybindings
                                             (chord-starts/context state {:repl-input/id view-id} nil))})

(defn changed?
  "True when what the keys depend on, besides the records, differs between the states `before` and `after`."
  [before after]
  (let [read #(select-keys % [:repl-input/settings :repl-input/keybindings :repl-input/chord-keybindings
                              :repl-input/connected?])]
    (not= (read before) (read after))))
