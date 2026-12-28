(ns calva.repl.webview.main
  (:require
   [calva.repl.webview.chords :as chords]
   [calva.repl.webview.input.editor :as input-editor]
   [calva.repl.webview.printed-code.block-folds :as block-folds]
   [calva.repl.webview.printed-code.editor :as printed-code-editor]
   [calva.repl.webview.tooltip :as tooltip]
   [calva.repl.webview.ui :as ui]))

(defn- init-repl-input!
  []
  (when-let [element (input-editor/mount-element)]
    (let [dataset (.-dataset element)]
      (ui/dispatch! [:repl-input/ax.init {:repl-input/id (.-replInputId dataset)
                                          :repl-input/enabled? (= "true" (.-replInputEnabled dataset))}]))))

(defn ^:export main []
  (.append js/document.body (tooltip/element))
  (ui/main)
  (ui/register-effect-handler! "repl-input" input-editor/exec-effect!)
  (ui/register-effect-handler! "printed-code" printed-code-editor/exec-effect!)
  (ui/register-effect-handler! "chords" chords/exec-effect!)
  (chords/listen!)
  (block-folds/listen!)
  (.addEventListener ui/output-dom-element "click"
                     #(some->> (printed-code-editor/clicked-block %) (vector :printed-code/ax.clicked) ui/dispatch!))
  (ui/post-to-host! {:command "page-loaded"})
  (init-repl-input!))
