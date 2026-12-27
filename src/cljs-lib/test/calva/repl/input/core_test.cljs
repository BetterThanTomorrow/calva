(ns calva.repl.input.core-test
  (:require
   [calva.repl.input.chord-starts :as chord-starts]
   [calva.repl.input.core :as sut]
   [calva.repl.input.host :as host]
   [calva.repl.webview.core :as webview]
   [calva.repl.webview.sidebar :as sidebar]
   [calva.util :as util]
   [cljs.test :refer-macros [deftest testing is]]))

(defn- fake-vscode-context
  "A context whose `workspaceState` keeps `stored` for every key."
  [stored]
  #js {:workspaceState #js {:get (fn [_k _default] stored)}
       :subscriptions #js []})

(def ^:private fake-vscode
  #js {:workspace #js {:onDidChangeConfiguration (fn [_listener] #js {})}
       :window #js {:onDidChangeActiveTerminal (fn [_listener] #js {})
                    :onDidChangeActiveColorTheme (fn [_listener] #js {})}
       :extensions #js {:onDidChange (fn [_listener] #js {})}})

(deftest init!-test
  (testing "starts with no history and no evaluated code when workspaceState keeps something else than a list"
    (let [state-before @host/!state
          adapter-before @host/!adapter
          vscode-context (fake-vscode-context 5)]
      (try
        (with-redefs [util/vscode-context (atom vscode-context)
                      util/vscode (atom fake-vscode)]
          (sut/init! #js {})
          (is (= [] (:repl-input.history/entries @host/!state)))
          (is (= [] (:repl-input/evaluated-code @host/!state)))
          (is (= 5 (.-length (.-subscriptions vscode-context)))
              "Listens for setting changes, terminal focus, and changes of the color theme, its settings and the installed themes"))
        (finally
          (reset! host/!state state-before)
          (reset! host/!adapter adapter-before))))))

(deftest output-chords-test
  (let [state-before @host/!state
        adapter-before @host/!adapter
        !posted (atom [])]
    (try
      (with-redefs [util/vscode-context (atom (fake-vscode-context []))
                    util/vscode (atom fake-vscode)
                    webview/output-view-webview-panel (atom :view)
                    sidebar/output-sidebar-webview-view (atom :sidebar)
                    webview/post-message-to-webview (fn [webview-host message]
                                                      (swap! !posted conj [webview-host message]))]
        (sut/init! #js {})
        (reset! !posted [])
        (swap! host/!state assoc :repl-input/chord-keybindings
               (chord-starts/by-first-key [{:key "cmd+k cmd+m"}
                                           {:key "ctrl+k a" :when "activeWebviewPanelId == 'calva.output-view'"}]))
        (is (= #{[:view {:command/name "output-chords" :output/chords #{"meta+k" "ctrl+k"}}]
                 [:sidebar {:command/name "output-chords" :output/chords #{"meta+k"}}]}
               (set @!posted))
            "Each view gets the keys that start a chord in its output when the keybindings have changed")
        (reset! !posted [])
        (swap! host/!state assoc :repl-input/last-focused "output-view")
        (is (= [] @!posted)
            "and nothing when something else has"))
      (finally
        (remove-watch host/!state ::sut/output-chords)
        (reset! host/!state state-before)
        (reset! host/!adapter adapter-before)))))
