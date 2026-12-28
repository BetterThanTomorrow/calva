(ns calva.repl.webview.chords
  "Cancels the keys of chords, keybindings such as `cmd+k cmd+m`, in an Output view's page, as VS Code does in
   its own windows. VS Code gets every key that is pressed in a webview, cancelled or not. A key the page
   doesn't cancel acts in the page, or in the operating system, too: `cmd+m` minimizes the window on macOS."
  (:require
   [calva.repl.webview.input.keys :as input-keys]))

(defonce ^{:private true
           :doc "The keys that start a chord, as key ids, by the place that has the focus."}
  !chord-starts (atom {}))

(defonce ^{:private true
           :doc "When the chord that waits for its next key started, or nil."}
  !chord-since (atom nil))

(defn- place
  [^js element]
  (cond
    (nil? element) :output
    (.closest element ".printed-code-editor") :printed-code
    (.closest element "#repl-input .cm-editor") :repl-input
    :else :output))

(defn- on-keydown!
  [^js event]
  (let [{:keys [cancel? chord-since]} (input-keys/chord-keydown (get @!chord-starts (place (.-target event)))
                                                                @!chord-since
                                                                (input-keys/keydown-event event))]
    (reset! !chord-since chord-since)
    (when cancel?
      (.preventDefault event))))

(defn listen!
  "Starts cancelling the page's chords, before any editor sees their keys. A window that loses the focus stops
   waiting for a chord's next key, as VS Code does."
  []
  (.addEventListener js/document "keydown" on-keydown! true)
  (.addEventListener js/window "blur" #(reset! !chord-since nil)))

(defn handle-action
  [db [action-type payload]]
  (case action-type
    :chords/ax.set-output-chords
    {:uf/db db
     :uf/fxs [[:chords/fx.set-chord-starts :output (:output/chords payload)]]}

    {:uf/db db}))

(defn exec-effect!
  [_dispatch! [fx-type & args]]
  (case fx-type
    :chords/fx.set-chord-starts
    (let [[place chord-starts] args]
      (swap! !chord-starts assoc place chord-starts))))
