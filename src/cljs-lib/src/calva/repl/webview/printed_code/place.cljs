(ns calva.repl.webview.printed-code.place
  "Where places in a printed code's text are in the window, in its block and in its editor, so the view can stay
   where it is when one takes the place of the other. The editor only draws the lines near the view, and guesses
   how high the others are, so with word wrap a line isn't at the same height in the two."
  (:require
   [calva.repl.webview.auto-scroll :as auto-scroll]))

(defn- shown-position
  "Returns `[node offset]` of the character at `offset` in the text of `element`, or nil when there is none, or
   it is folded."
  [element offset]
  (let [^js walker (js/document.createTreeWalker element js/NodeFilter.SHOW_TEXT)]
    (loop [^js node (.nextNode walker)
           offset offset]
      (cond
        (nil? node) nil
        (<= (.. node -data -length) offset) (recur (.nextNode walker) (- offset (.. node -data -length)))
        (.closest (.-parentElement node) "[hidden]") nil
        :else [node offset]))))

(defn- character-top
  "Returns the top of the character at `offset` in the text of the `code` element, or nil when none shows there."
  [code offset]
  (when-let [[node in-node] (shown-position code offset)]
    (let [range (js/document.createRange)]
      (.setStart range node in-node)
      (.setEnd range node (inc in-node))
      (some (fn [^js rect]
              (when (pos? (.-height rect))
                (.-top rect)))
            (array-seq (.getClientRects range))))))

(defn in-block
  "Returns the top of the text at `offset` in the `code` element of a block: of the character after it, or when
   none shows there, as at a fold or the end, of the one before it. Nil when neither shows."
  [code offset]
  (or (character-top code offset)
      (when (pos? offset)
        (character-top code (dec offset)))))

(defn in-editor
  "Returns the top of the text at `offset` in the editor `view`, measured anew, or where the editor guesses that
   its line is, when it isn't drawn."
  [^js view offset]
  (.requestMeasure view)
  (if-let [^js coords (.coordsAtPos view offset)]
    (.-top coords)
    (+ (.-documentTop view) (.-top (.lineBlockAt view offset)))))

(defn to-hold-when-closing
  "Returns `[top place-top]` for `auto-scroll/hold-place!`, of the place to hold when the block of `code` is drawn
   in place of the editor `view`: the text at the top of the view when the editor reaches above it, and the end
   of the output block when all of the editor is above it. Nil when the editor starts in the view or below it,
   since nothing above it changes."
  [^js view ^js code]
  (let [view-top (auto-scroll/view-top)
        ^js editor (.getBoundingClientRect (.-dom view))]
    (cond
      (<= view-top (.-top editor)) nil
      (<= (.-bottom editor) view-top) (let [^js block (.closest code "#output > *")
                                            bottom #(.-bottom (.getBoundingClientRect block))]
                                        [(bottom) bottom])
      :else (let [offset (.posAtCoords view #js {:x (inc (.-left editor)) :y (inc view-top)} false)]
              [(in-editor view offset) #(in-block code offset)]))))
