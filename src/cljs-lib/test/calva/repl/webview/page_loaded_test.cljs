(ns calva.repl.webview.page-loaded-test
  (:require
   [calva.repl.input.chord-starts :as chord-starts]
   [calva.repl.input.host :as input-host]
   [calva.repl.webview.core :as sut]
   [calva.repl.webview.output-log :as output-log]
   [calva.util :as util]
   [cljs.test :refer-macros [deftest is]]))

(deftest page-loaded-test
  (let [!listener (atom nil)
        !posted (atom [])
        webview-host #js {:webview #js {:onDidReceiveMessage #(reset! !listener %)}}
        stdout (fn [output] {:command/name "show-stdout" :output output})]
    (with-redefs [util/vscode (atom (clj->js {:window {:activeColorTheme {:kind 2}}}))
                  util/vscode-context (atom nil)
                  output-log/!log (atom output-log/empty-log)
                  sut/word-wrap? (constantly true)
                  sut/get-output-views-font-scale-setting (constantly 1.5)
                  sut/image-display (constantly "raw")
                  sut/accessibility-support (constantly {:accessibility-support? true})
                  sut/max-output-characters (constantly 5000)
                  sut/set-code-theme! (fn [_context theme] (swap! !posted conj theme))
                  sut/post-message-to-webview (fn [host message]
                                                (is (= webview-host host))
                                                (swap! !posted conj message))
                  input-host/enabled? (constantly true)
                  input-host/load-keybindings! #(swap! !posted conj :keybindings-loaded)
                  input-host/!state (atom {:repl-input/settings {}
                                           :repl-input/chord-keybindings (chord-starts/by-first-key [{:key "cmd+k cmd+m"}])})]
      (output-log/log! "output-view" (stdout "the view's"))
      (output-log/log! "output-sidebar" (stdout "the sidebar's"))
      (output-log/log! "output-view" (stdout "the view's latest"))
      (sut/listen-for-page-loaded! webview-host "output-view")
      (@!listener #js {:command "repl-input-changed"})
      (is (empty? @!posted)
          "Other messages are left to the other listeners")
      (let [expected [{:command/name "set-word-wrap" :word-wrap true}
                      {:command/name "set-base-font-scale" :scale 1.5}
                      {:command/name "set-image-display" :image-display "raw"}
                      {:command/name "set-accessibility-support" :accessibility-support? true}
                      {:command/name "set-max-output-characters" :max-output-characters 5000}
                      {:command/name "repl-input-enabled" :repl-input/id "output-view" :repl-input/enabled? true}
                      {:command/name "output-chords" :output/chords #{"meta+k"}}
                      {:color-theme-kind 2 :webview-panel webview-host}
                      {:command/name "clear-output-view"}
                      (stdout "the view's")
                      (stdout "the view's latest")
                      :keybindings-loaded]]
        (@!listener #js {:command "page-loaded"})
        (is (= expected @!posted)
            (str "A loaded page gets the settings, the chords, the code theme, and after a clear, the view's logged "
                 "output, and the keybindings are read, for the chords also without a REPL Input"))
        (reset! !posted [])
        (@!listener #js {:command "page-loaded"})
        (is (= expected @!posted)
            "A page that loads again gets it all again")))))
