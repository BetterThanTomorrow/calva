(ns calva.repl.webview.printed-code.block-folds
  "The folds of the printed code blocks, kept by `code` element, and drawn in it. Printed code's editor starts
   with them, and leaves its own when it closes. The folded text stays in the element, hidden, so the element's
   text is whole, and the view's find finds text in it."
  (:require
   [calva.repl.webview.code-highlight :as code-highlight]
   [calva.repl.webview.error-element :as error-element]
   [calva.repl.webview.printed-code.folds :as folds]
   [clojure.string :as string]))

(defonce ^{:private true :doc "The folds of each printed code element, by the element."}
  !folds
  (js/WeakMap.))

(defn folds-of
  "Returns the folds of the printed `code` element."
  [^js code]
  (.get !folds code))

(defn- fold->attribute
  [fold]
  (string/join " " fold))

(defn- attribute->fold
  [value]
  (mapv parse-long (string/split value #" ")))

(defn marker
  "Returns the chevron of a form that is `open?`, or folded."
  [open?]
  (let [marker (js/document.createElement "span")]
    (set! (.-className marker) (str "printed-code-fold-marker " (if open? "open" "folded")))
    (set! (.-innerHTML marker) (str "<svg viewBox=\"0 0 16 16\" aria-hidden=\"true\"><path d=\""
                                    error-element/chevron-path "\"/></svg>"))
    marker))

(defn- unfolds!
  "Marks `element` as what a click unfolds `fold` on, and returns it."
  [^js element fold]
  (.setAttribute element "data-unfolds" (fold->attribute fold))
  element)

(defn- placeholder
  []
  (let [placeholder (js/document.createElement "span")]
    (set! (.-className placeholder) "printed-code-fold-placeholder")
    placeholder))

(declare nodes)

(defn- folded-text
  "Returns the element with the `parts` of the text of `fold`, which the browser shows when its find finds
   text in it."
  [fold parts]
  (let [folded (js/document.createElement "span")]
    (set! (.-className folded) "printed-code-folded")
    (.setAttribute folded "data-fold" (fold->attribute fold))
    (.setAttribute folded "hidden" "until-found")
    (run! #(.appendChild folded %) (nodes parts))
    folded))

(defn- nodes
  "Returns the DOM nodes of `parts`, those `folds/folded-parts` returns."
  [parts]
  (mapcat (fn [part]
            (case (when (vector? part) (first part))
              :chevron [(unfolds! (marker false) (second part))]
              :folded (let [[_ fold parts] part]
                        [(folded-text fold parts) (unfolds! (placeholder) fold)])
              [(code-highlight/part-node part)]))
          parts))

(defn- drawn-parts
  "Returns the parts that `element` is drawn with, as `code-highlight/spans` returns them, without its folds."
  [^js element]
  (mapcat (fn [^js child]
            (cond
              (nil? (.-tagName child)) [(.-textContent child)]
              (.getAttribute child "data-fold") (drawn-parts child)
              (.getAttribute child "data-unfolds") nil
              :else [[:span {:class (.-className child)} (.-textContent child)]]))
          (array-seq (.-childNodes element))))

(defn- draw-folds!
  "Draws the `code` element, as it is drawn now, with its folds."
  [^js code]
  (let [drawn (nodes (folds/folded-parts (.-textContent code) (vec (drawn-parts code)) (folds-of code)))]
    (.replaceChildren code)
    (run! #(.appendChild code %) drawn)))

(defn set-code!
  "Draws the text of the `code` element, colored with `ranges` and marked with `marks` when it gets them, with
   its folds."
  ([^js code]
   (set! (.-textContent code) (.-textContent code))
   (when (seq (folds-of code))
     (draw-folds! code)))
  ([^js code ranges marks]
   (code-highlight/set-spans! code (.-textContent code) ranges marks)
   (when (seq (folds-of code))
     (draw-folds! code))))

(defn set-folds!
  "Keeps `folds` as the folds of the printed `code` element, and draws them in it."
  [^js code folds]
  (when (not= (set folds) (set (folds-of code)))
    (.set !folds code (vec folds))
    (draw-folds! code)))

(defonce ^{:private true :doc "The folds that an element drawn anew took over, by the element."}
  !taken-folds
  (js/WeakMap.))

(defn- codes
  [^js element]
  (array-seq (.querySelectorAll element "code.output-code")))

(defn- last-folds
  "Returns `[text folds]` of each printed code in `element`, in order, or those it took over when it shows none."
  [^js element]
  (or (not-empty (mapv (juxt #(.-textContent ^js %) folds-of) (codes element)))
      (.get !taken-folds element)))

(defn take-over-folds!
  "Gives the printed code in `element` the folds of the code in `earlier`, the element that it takes the place
   of. An element that shows no code, as a folded error, keeps them for the one that takes its place."
  [^js element ^js earlier]
  (when-let [taken (last-folds earlier)]
    (.set !taken-folds element taken)
    (doseq [[^js code [text folds]] (map vector (codes element) taken)
            :when (= text (.-textContent code))]
      (set-folds! code folds))))

(defn colored?
  "True when the printed `code` element is drawn with the spans of its colors."
  [^js code]
  (boolean (some #(not (or (.getAttribute ^js % "data-fold") (.getAttribute ^js % "data-unfolds")))
                 (array-seq (.querySelectorAll code "span")))))

(defn clicked-fold
  "Returns the fold that a click on `target` unfolds, or nil."
  [^js target]
  (some-> (.closest target "[data-unfolds]") (.getAttribute "data-unfolds") attribute->fold))

(defn- on-found!
  "Takes the fold that the browser is about to show the text of, for its find, and those inside it, out of the
   folds of its code. The text's own nodes stay, for the browser to scroll to."
  [^js event]
  (when-let [^js folded (.closest (.-target event) "[data-fold]")]
    (let [^js code (.closest folded "code")
          fold (.getAttribute folded "data-fold")]
      (.set !folds code (folds/without-fold (folds-of code) (attribute->fold fold)))
      (run! #(.remove ^js %) (array-seq (.querySelectorAll code (str "[data-unfolds=\"" fold "\"]")))))))

(defn- folded-text-selected?
  "True when the page's selection reaches into a folded text."
  []
  (let [selection (js/getSelection)]
    (some #(.containsNode selection % true)
          (array-seq (js/document.querySelectorAll "[data-fold][hidden]")))))

(defn- show-while-copying!
  "Shows the folded text while the browser copies a selection of it, since it leaves hidden text out."
  []
  (when (folded-text-selected?)
    (let [class-list (.. js/document -body -classList)]
      (.add class-list "copying")
      (js/setTimeout #(.remove class-list "copying") 0))))

(defn listen!
  "Starts unfolding what the view's find finds, and copying folded text with the text around it."
  []
  (.addEventListener js/document "beforematch" on-found! true)
  (.addEventListener js/document "copy" show-while-copying! true))
