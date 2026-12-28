(ns calva.repl.input.page-keys-test
  (:require
   [calva.repl.input.chord-starts :as chord-starts]
   [calva.repl.input.command-keys :as command-keys]
   [calva.repl.input.page-keys :as sut]
   [cljs.test :refer-macros [deftest testing is]]))

(def ^:private keybindings
  [{:command "workbench.action.minimizeWindow" :key "cmd+m"}
   {:command "workbench.action.toggleMaximizeEditorGroup" :key "cmd+k cmd+m"}
   {:command "calva.jackIn" :key "ctrl+alt+c ctrl+alt+j" :when "calva:keybindingsEnabled"}
   {:command "paredit.forwardSexp" :key "alt+right" :when "calva:replInputFocused || calva:printedCodeFocused"}
   {:command "calva.replInput.historyPrevious" :key "cmd+k" :when "calva:replInputFocused"}])

(def ^:private state
  {:repl-input/settings {"calva.keybindingsEnabled" true}
   :repl-input/keybindings (command-keys/parsed (drop 2 keybindings))
   :repl-input/chord-keybindings (chord-starts/by-first-key keybindings)})

(def ^:private record
  {:repl-input/id "output-view"})

(deftest keys-test
  (testing "each place leaves VS Code the keys of Calva's keybindings, and the chords, that hold there"
    (is (= {:keys #{"ctrl+alt+c" "alt+right" "cmd+k"}
            :chords #{"ctrl+alt+c"}
            :completion-list-keys #{"ctrl+alt+c" "alt+right" "cmd+k"}}
           (sut/repl-input-keys state record))
        "In the REPL Input, a single key that comes after a chord with the same first key wins")
    (is (= {:keys #{"ctrl+alt+c" "alt+right"} :chords #{"ctrl+alt+c" "meta+k"}}
           (sut/printed-code-keys state record)))
    (is (= {:command/name "output-chords" :output/chords #{"ctrl+alt+c" "meta+k"}}
           (sut/output-chords-message state "output-view")))))

(deftest changed?-test
  (is (not (sut/changed? state (assoc state :repl-input/focused "output-view"))))
  (is (sut/changed? state (assoc state :repl-input/chord-keybindings {})))
  (is (sut/changed? state (assoc state :repl-input/connected? true))))
