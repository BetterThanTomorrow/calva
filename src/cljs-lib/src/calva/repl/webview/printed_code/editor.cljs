(ns calva.repl.webview.printed-code.editor
  "The printed code's editor: a read-only CodeMirror editor in place of a printed code block, one at a time,
   with a cursor and selections that Paredit moves, drawn in the block's colors."
  (:require
   [calva.repl.webview.auto-scroll :as auto-scroll]
   [calva.repl.webview.input.commands :as commands]
   [calva.repl.webview.input.editor :as input-editor]
   [calva.repl.webview.input.highlighting :as highlighting]
   [calva.repl.webview.printed-code.block-folds :as block-folds]
   [calva.repl.webview.printed-code.folds :as folds]
   [calva.repl.webview.printed-code.place :as place]
   ["@codemirror/language" :refer [codeFolding foldedRanges foldEffect foldGutter foldKeymap foldService]]
   ["@codemirror/state" :refer [Compartment EditorSelection EditorState StateEffect StateField]]
   ["@codemirror/view" :refer [EditorView drawSelection keymap]]))

(defn- text-offset
  "Returns the offset in the text of the `code` element of the DOM position at `offset` in `node`."
  [^js code ^js node offset]
  (let [range (js/document.createRange)]
    (.setStart range code 0)
    (.setEnd range node offset)
    (.. range toString -length)))

(defonce ^:private ^{:doc "The colors each printed code element is drawn with, `{:ranges :marks}`, by the element."}
  !drawn-colors (js/WeakMap.))


(defn- clicked-selections
  "Returns the page's selection as offsets in the text of the `code` element, outside its folds, or nil when it
   reaches outside the element, as a drag across blocks does."
  [^js code]
  (let [selection (js/window.getSelection)
        anchor (.-anchorNode selection)
        focus (.-focusNode selection)]
    (when (and anchor focus (.contains code anchor) (.contains code focus))
      [(mapv #(folds/outside-folds (block-folds/folds-of code) %)
             [(text-offset code anchor (.-anchorOffset selection))
              (text-offset code focus (.-focusOffset selection))])])))

(defn clicked-block
  "Returns `{:code :selections :unfold :colors}` for a click `event` in a printed code block, or nil. A click
   on a fold unfolds it, with the cursor where it starts. Any other has the page's selection, and is nil when
   that reaches outside the block."
  [^js event]
  (when-let [^js code (some-> ^js (.-target event) (.closest "code.output-code"))]
    (let [[from :as fold] (block-folds/clicked-fold (.-target event))]
      (when-let [selections (if fold [[from from]] (clicked-selections code))]
        {:code code
         :selections selections
         :unfold fold
         :colors (.get !drawn-colors code)}))))

(def ^:private theme
  (.theme EditorView
          #js {"&" #js {:color "var(--vscode-editor-foreground)"
                        :backgroundColor "var(--vscode-editor-background)"
                        :fontFamily "var(--vscode-editor-font-family, monospace)"
                        :fontSize "calc(var(--vscode-editor-font-size, 12px) * var(--calva-output-font-scale, 1))"}
               "&.cm-focused" #js {:outline "none"}
               ".cm-scroller" #js {:fontFamily "inherit"
                                   :lineHeight "normal"}
               ".cm-content" #js {:caretColor "var(--vscode-editorCursor-foreground)"
                                  :padding "1em 0"}
               ;; The fold gutter takes the 1em the block has on the left, so the text stays where it was
               ".cm-line" #js {:padding "0 1em 0 0"}
               ".cm-gutters" #js {:backgroundColor "transparent"
                                  :border "none"}
               ".cm-foldGutter .cm-gutterElement" #js {:width "1em"
                                                       :padding "0"
                                                       :display "flex"
                                                       :alignItems "center"
                                                       :justifyContent "center"
                                                       :cursor "pointer"}
               ".printed-code-fold-marker" #js {:display "flex"
                                                :opacity "0"
                                                :transition "opacity 0.1s"}
               ".cm-gutters:hover .printed-code-fold-marker, .printed-code-fold-marker.folded" #js {:opacity "1"}
               ".printed-code-fold-marker svg" #js {:width "0.9em"
                                                    :height "0.9em"
                                                    :fill "var(--vscode-icon-foreground, #c5c5c5)"
                                                    :transition "transform 0.1s ease-out"}
               ".printed-code-fold-marker.open svg" #js {:transform "rotate(90deg)"}
               ".cm-foldPlaceholder" #js {:color "var(--vscode-editor-foldPlaceholderForeground, var(--vscode-descriptionForeground))"
                                          :backgroundColor "transparent"
                                          :border "none"
                                          :margin "0"
                                          :padding "0 1px"}
               ;; On the baseline it makes a line with a fold a pixel higher than the block has it
               ".cm-widgetBuffer" #js {:verticalAlign "text-top"}
               ".cm-cursor, .cm-dropCursor" #js {:borderLeftColor "var(--vscode-editorCursor-foreground)"}
               "&.cm-focused > .cm-scroller > .cm-selectionLayer .cm-selectionBackground, .cm-selectionBackground"
               #js {:backgroundColor "var(--vscode-editor-selectionBackground)"}}))

(defonce ^:private set-forms-effect (.define StateEffect))

(def ^:private forms-field
  "The folds of the editor's forms, `[from to]` in the order they open, from the extension's brackets. Text
   too long for those has the fold of its outermost form."
  (.define StateField
           #js {:create (constantly [])
                :update (fn [forms ^js transaction]
                          (reduce (fn [forms ^js effect]
                                    (if (.is effect set-forms-effect) (.-value effect) forms))
                                  forms
                                  (.-effects transaction)))}))

(def ^:private folding
  #js [forms-field
       (.of foldService (fn [^js state line-start line-end]
                          (when-let [[from to] (folds/fold-at (.field state forms-field) line-start line-end)]
                            #js {:from from :to to})))
       (codeFolding #js {:placeholderText "…"})
       (foldGutter #js {:markerDOM block-folds/marker
                        ;; A press in the gutter keeps the focus, which would close the editor if it left
                        :domEventHandlers #js {:mousedown (constantly true)}
                        :foldingChanged (fn [^js update]
                                          (not (identical? (.. update -startState (field forms-field))
                                                           (.. update -state (field forms-field)))))})
       (.of keymap foldKeymap)])

(defonce ^:private command-keys-compartment (Compartment.))

(defonce ^:private line-wrapping-compartment (Compartment.))

(defonce ^:private ^{:doc "The editor, `{:view :code}`, with the `code` element it stands in for, or nil."}
  !editor (atom nil))

(defn- editor-selection
  [selections]
  (.create EditorSelection (into-array (for [[anchor head] selections] (.range EditorSelection anchor head)))))

(defn- selections
  [^js state]
  (mapv (fn [^js r] [(.-anchor r) (.-head r)]) (.. state -selection -ranges)))

(defn- fold!
  "Folds the `folds` in the editor `view`. They can be in any order, while CodeMirror only takes them sorted."
  [^js view folds]
  (.dispatch view #js {:effects (into-array (for [[from to] (sort folds)]
                                              (.of foldEffect #js {:from from :to to})))}))

(defn- folds-in
  "Returns the folds of the editor `view`."
  [^js view]
  (let [!folds (atom [])]
    (.between (foldedRanges (.-state view)) 0 (.. view -state -doc -length)
              (fn [from to]
                (swap! !folds conj [from to])
                js/undefined))
    @!folds))

(defn- clear-selection-in!
  "Clears the page's selection when it is in `element`, which is about to go. Else the browser leaves the
   cursor next to the block, and doesn't move it for a click at the end of the block's text."
  [^js element]
  (let [selection (js/window.getSelection)]
    (when (.contains element (.-anchorNode selection))
      (.removeAllRanges selection))))

(defn unmount!
  "Draws the printed code block again in place of the editor, with its folds, when there is one, scrolled as
   far sideways as the editor. What shows at the top of the view stays there."
  [dispatch!]
  (when-let [{:keys [^js view ^js code]} @!editor]
    (let [to-hold (place/to-hold-when-closing view code)
          sideways (.. view -scrollDOM -scrollLeft)]
      (reset! !editor nil)
      (block-folds/set-folds! code (folds-in view))
      (.. code -style (removeProperty "display"))
      (clear-selection-in! (.-dom view))
      (.destroy view)
      (some->> to-hold (apply auto-scroll/hold-place!))
      (set! (.-scrollLeft code) sideways)
      (dispatch! [:printed-code/ax.unmounted]))))

(defn unmount-in!
  "Draws the printed code block again in place of the editor, when the editor is in one of `elements`."
  [dispatch! elements]
  (when-let [code (:code @!editor)]
    (when (some #(.contains ^js % code) elements)
      (unmount! dispatch!))))

(defn- leave-to-output!
  "When the editor `view` has one cursor and no selection, draws the block again in place of it and gives the
   focus to the output, so the keys that scroll scroll it, and returns true. Otherwise Escape is left to
   the editor's own keys, which reduce the selection."
  [dispatch! ^js view]
  (let [selection (.. view -state -selection)]
    (when (and (= 1 (.. selection -ranges -length))
               (.. selection -main -empty))
      (unmount! dispatch!)
      (some-> (js/document.getElementById "output-scroller") (.focus #js {:preventScroll true}))
      true)))

(defn- unmount-when-focus-moved-within-page!
  "Draws the block again when the focus left `view` for another place in the page. When the window lost the
   focus, the editor stays, and gets the focus back with the window."
  [dispatch! ^js view]
  (js/setTimeout #(when (and (= view (:view @!editor))
                             (js/document.hasFocus)
                             (not (.-hasFocus view)))
                    (unmount! dispatch!))
                 0))

(defn- extensions
  [dispatch!]
  #js [theme
       ;; Registered first, the bracket marks are the inner spans, so the rainbow colors win over token colors
       input-editor/bracket-marks
       highlighting/field
       (.of (.-readOnly EditorState) true)
       (.of (.-editorAttributes EditorView) #js {:class "printed-code-editor"})
       (.of command-keys-compartment #js [])
       (drawSelection)
       folding
       (.of keymap #js [#js {:key "Escape" :run #(boolean (leave-to-output! dispatch! %))}])
       (.of keymap commands/keymap)
       (.of line-wrapping-compartment (input-editor/line-wrapping (input-editor/output-word-wrap?)))
       (.of (.-cspNonce EditorView) (or (some-> (js/document.querySelector "script[nonce]") .-nonce) ""))
       (.of (.-updateListener EditorView)
            (fn [^js update]
              (when (.-selectionSet update)
                (dispatch! [:printed-code/ax.changed {:selections (selections (.-state update))}]))))
       (.domEventHandlers EditorView
                          #js {:focus (fn [_ ^js view]
                                        (dispatch! [:printed-code/ax.focused {:text (.. view -state -doc toString)
                                                                              :selections (selections (.-state view))}])
                                        false)
                               :blur (fn [_ ^js view]
                                       (dispatch! [:printed-code/ax.blurred])
                                       (unmount-when-focus-moved-within-page! dispatch! view)
                                       false)})])

(defn- set-marks!
  [^js view ranges]
  (.dispatch view #js {:effects (.of input-editor/set-bracket-marks (highlighting/mark-decorations ranges))}))

(defn- mount!
  "Puts an editor with the text of the printed code `code` element, its `selections`, its folds, but for
   `unfold`, and its `colors`, `{:ranges :marks}`, in place of the element, and gives it the focus. The line of
   the cursor stays where it is, and the text as far sideways as it is scrolled."
  [dispatch! {:keys [^js code selections unfold colors]}]
  (unmount! dispatch!)
  (let [{:keys [ranges marks]} colors
        cursor (second (first selections))
        cursor-top (place/in-block code cursor)
        sideways (.-scrollLeft code)
        state (.create EditorState #js {:doc (.-textContent code)
                                        :selection (editor-selection selections)
                                        :extensions (extensions dispatch!)})
        view (EditorView. #js {:state state})
        code-style (js/getComputedStyle code)]
    ;; The block's padding varies, as between the lines of a result with images
    (set! (.. view -contentDOM -style -paddingTop) (.-paddingTop code-style))
    (set! (.. view -contentDOM -style -paddingBottom) (.-paddingBottom code-style))
    ;; Evaluated code can be several forms, results and ex-data are one
    (when-let [fold (when (and (= "plain" (.getAttribute code "data-highlighted"))
                               (not (.closest code ".evaluated-code-container")))
                      (folds/outermost-form (.-textContent code)))]
      (.dispatch view #js {:effects (.of set-forms-effect [fold])}))
    (fold! view (remove #{unfold} (block-folds/folds-of code)))
    (.after code (.-dom view))
    (.. code -style (setProperty "display" "none"))
    (reset! !editor {:view view :code code})
    (input-editor/listen-for-window-focus!)
    (when (seq ranges)
      (highlighting/set-layer! view :grammar ranges))
    (set-marks! view marks)
    (.focus view)
    (when cursor-top
      (auto-scroll/hold-place! cursor-top #(place/in-editor view cursor)))
    (set! (.. view -scrollDOM -scrollLeft) sideways)))

(defn drawn!
  "Remembers that the printed `code` element is drawn with `colors`, `{:ranges :marks}`, for its editor to
   start with, and colors the editor standing in for it. The editor's bracket marks come from the extension
   while it is open."
  [^js code {:keys [ranges] :as colors}]
  (.set !drawn-colors code colors)
  (when-let [^js view (when (= code (:code @!editor)) (:view @!editor))]
    (highlighting/set-layer! view :grammar ranges)))

(defn drawn-colors
  "Returns the colors the printed `code` element was last drawn with, `{:ranges :marks}`, or nil."
  [^js code]
  (.get !drawn-colors code))

(defn open-code
  "Returns the printed code element the editor stands in for, or nil when no editor is open."
  []
  (:code @!editor))

(defn- set-line-wrapping!
  [wrap?]
  (when-let [^js view (:view @!editor)]
    (.dispatch view #js {:effects (.reconfigure line-wrapping-compartment (input-editor/line-wrapping wrap?))})))

(defn- set-selections!
  [selections]
  (when-let [^js view (:view @!editor)]
    (.dispatch view #js {:selection (editor-selection selections)
                         :scrollIntoView true})))

(defn- set-forms!
  "Gives the editor the folds of the forms of its text with the painter's `brackets`, `[from to depth]`."
  [brackets]
  (when-let [^js view (when (seq brackets) (:view @!editor))]
    (let [forms (folds/forms (.. view -state -doc toString) brackets)]
      (when (not= forms (.. view -state (field forms-field)))
        (.dispatch view #js {:effects (.of set-forms-effect forms)})))))

(defn- set-command-keys!
  [command-keys]
  (when-let [^js view (:view @!editor)]
    (.dispatch view #js {:effects (.reconfigure command-keys-compartment
                                                (input-editor/command-keys-handler command-keys))})))

(defn exec-effect!
  [dispatch! [fx-type & args]]
  (case fx-type
    :printed-code/fx.mount (mount! dispatch! (first args))
    :printed-code/fx.unmount (unmount! dispatch!)
    :printed-code/fx.set-selections (set-selections! (first args))
    :printed-code/fx.set-marks (some-> (:view @!editor) (set-marks! (first args)))
    :printed-code/fx.set-forms (set-forms! (first args))
    :printed-code/fx.set-command-keys (set-command-keys! (first args))
    :printed-code/fx.set-line-wrapping (set-line-wrapping! (first args))
    :printed-code/fx.focus (some-> (:view @!editor) input-editor/focus-now-or-later!)))
