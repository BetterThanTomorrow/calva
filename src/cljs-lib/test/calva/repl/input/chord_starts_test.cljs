(ns calva.repl.input.chord-starts-test
  (:require
   [calva.repl.input.chord-starts :as sut]
   [cljs.test :refer-macros [deftest testing is]]))

(def ^:private state
  {:repl-input/settings {"calva.keybindingsEnabled" true}
   :repl-input/connected? false})

(defn- starts
  "Returns the keys that start a chord in the output of `view-id`, or with `focused-context`, in an editor in
   it, with `keybindings` of `[key when]` in VS Code's order."
  ([keybindings] (starts keybindings "output-view" nil))
  ([keybindings view-id focused-context]
   (sut/chord-starts (sut/by-first-key (map (fn [[k when-clause]] {:key k :command "c" :when when-clause}) keybindings))
                     (sut/context state {:repl-input/id view-id} focused-context))))

(deftest chord-starts-test
  (testing "the first keys of chords, in the page's form"
    (is (= #{"meta+k" "shift+meta+[comma]"}
           (starts [["cmd+k cmd+m"] ["cmd+k cmd+s"] ["cmd+m"] ["cmd+shift+[Comma] n"]]))))
  (testing "the last keybinding that holds decides"
    (is (= #{} (starts [["ctrl+k ctrl+m"] ["ctrl+k"]]))
        "A user's single key after VS Code's chord, however it is spelled")
    (is (= #{"ctrl+shift+k"} (starts [["ctrl+shift+k"] ["Shift+Ctrl+K m"]]))
        "A chord after a single key"))
  (testing "a single key for a place that doesn't have the focus leaves the chord"
    (doseq [when-clause ["terminalFocus && terminalHasBeenCreated"
                         "filesExplorerFocus && !inputFocus"
                         "inChat"
                         "sideBarFocus"
                         "vim.active && vim.mode == 'Normal' && editorTextFocus"
                         "editorTextFocus && resourceExtname in some.exts"]]
      (is (= #{"meta+k"} (starts [["cmd+k cmd+m"] ["cmd+k" when-clause]]))
          when-clause)))
  (testing "a when clause that can't be known"
    (is (= #{} (starts [["escape escape" "inZenMode"]]))
        "makes no chord")
    (is (= #{} (starts [["cmd+k cmd+m"] ["cmd+k" "someExtension.active"]]))
        "lets a single key win, so the page never cancels a key that is typed")
    (is (= #{} (starts [["cmd+k cmd+m"] ["cmd+k" "sideBarFocus"]] "output-sidebar" nil))
        "The Output Sidebar can be in a side bar")))

(deftest places-test
  (let [keybindings [["cmd+k cmd+m"]
                     ["cmd+k" "focusedView == 'calva.output-sidebar'"]
                     ["ctrl+alt+j a" "calva:keybindingsEnabled && calva:replInputFocused"]
                     ["ctrl+alt+p a" "calva:printedCodeFocused || editorTextFocus"]
                     ["ctrl+alt+v a" "activeWebviewPanelId == 'calva.output-view'"]]]
    (is (= #{"meta+k" "ctrl+alt+v"} (starts keybindings))
        "The output of the Output View")
    (is (= #{} (starts keybindings "output-sidebar" nil))
        "The output of the Output Sidebar")
    (is (= #{"meta+k" "ctrl+alt+v" "ctrl+alt+j"} (starts keybindings "output-view" "calva:replInputFocused"))
        "The REPL Input")
    (is (= #{"meta+k" "ctrl+alt+v" "ctrl+alt+p"} (starts keybindings "output-view" "calva:printedCodeFocused"))
        "Printed code")))

(deftest by-first-key-test
  (is (= {"meta+k" [{:chord? false :when-clause/expr [:key "terminalFocus"]}
                    {:chord? true :when-clause/expr nil}]}
         (sut/by-first-key [{:key "cmd+k cmd+m"} {:key "cmd+m"} {:key "cmd+k" :when "terminalFocus"}]))
      "Only the keys that start a chord, with the latest keybinding first"))
