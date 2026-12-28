(ns calva.repl.webview.printed-code.block-folds-test
  (:require
   [calva.repl.webview.fake-document :as fake-document]
   [calva.repl.webview.printed-code.block-folds :as sut]
   [cljs.test :refer-macros [deftest is testing]]))

(def ^:private text "{:a [1\n     2]\n :b 3}")

(def ^:private vector-fold [5 13])

(def ^:private map-fold [1 20])

(def ^:private colors
  [[1 3 "#ff0000"] [5 6 "#00ff00"] [12 13 "#00ff00"]])

(defn- code-element
  ([] (code-element text))
  ([text] (fake-document/hiccup-element [:code {:class ["output-code" "clojure-code"]} text])))

(defn- look
  "Returns what `element` shows, with a chevron as `>`, and a folded text as `…`."
  [^js element]
  (apply str (map (fn [^js child]
                    (cond
                      (nil? (.-tagName child)) (.-textContent child)
                      (.getAttribute child "data-fold") (when-not (.getAttribute child "hidden") (look child))
                      (.getAttribute child "data-unfolds") (if (= "printed-code-fold-placeholder" (.-className child)) "…" ">")
                      :else (.-textContent child)))
                  (array-seq (.-children element)))))

(defn- colored-texts
  [^js code]
  (for [^js span (array-seq (.querySelectorAll code "span"))
        :when (re-find #"^code-color" (str (.-className span)))]
    (.-textContent span)))

(deftest set-folds-test
  (let [code (code-element)]
    (sut/set-folds! code [vector-fold])
    (is (= ">{:a […]\n :b 3}" (look code))
        "The folded text is hidden, with a chevron where its line starts")
    (is (= text (.-textContent code))
        "and still in the element's text")
    (sut/set-folds! code [vector-fold map-fold])
    (is (= ">{…}" (look code))
        "Only the outermost folds are drawn")
    (is (= [vector-fold map-fold] (sut/folds-of code))
        "All are kept")
    (sut/set-folds! code [])
    (is (= text (look code))
        "Without folds, the text is drawn as it was")))

(deftest set-code-test
  (testing "the colors and the folds are drawn together, whichever changes"
    (let [code (code-element)]
      (sut/set-code! code colors [])
      (is (sut/colored? code))
      (sut/set-folds! code [vector-fold])
      (is (= [":a" "1" "2"] (colored-texts code))
          "Folding keeps the colors")
      (sut/set-code! code)
      (is (= [">{:a […]\n :b 3}" text] [(look code) (.-textContent code)])
          "Drawing the code without colors keeps the folds")
      (is (not (sut/colored? code))
          "and the spans of the folds aren't colors")
      (sut/set-code! code colors [])
      (is (= [">{:a […]\n :b 3}" [":a" "1" "2"]] [(look code) (colored-texts code)])
          "Coloring it keeps them too"))))

(deftest clicked-fold-test
  (let [code (code-element)]
    (sut/set-folds! code [vector-fold])
    (is (= [vector-fold vector-fold]
           (map sut/clicked-fold (array-seq (.querySelectorAll code "[data-unfolds]"))))
        "The chevron and the placeholder unfold it")
    (is (nil? (sut/clicked-fold (.querySelector code ".printed-code-folded"))))
    (is (nil? (sut/clicked-fold code)))))

(defn- error-with
  "Returns an error's element that shows printed code with the `texts`."
  [& texts]
  (let [error (fake-document/hiccup-element [:div])]
    (run! #(.appendChild error (code-element %)) texts)
    error))

(defn- all-folds
  [^js error]
  (mapv sut/folds-of (array-seq (.querySelectorAll error "code"))))

(deftest take-over-folds-test
  (let [other "{:other [1\n 2]}"
        earlier (error-with text text other)
        drawn-again (error-with text text other)]
    (sut/set-folds! (.querySelector earlier "code") [vector-fold])
    (sut/take-over-folds! drawn-again earlier)
    (is (= [[vector-fold] nil nil] (all-folds drawn-again))
        "Code gets the folds of the code in its place, also when two have the same text")
    (is (= ">{:a […]\n :b 3}" (look (.querySelector drawn-again "code"))))
    (testing "an error that is folded and unfolded has its folds"
      (let [folded (error-with)
            unfolded (error-with text text other)]
        (sut/take-over-folds! folded drawn-again)
        (sut/take-over-folds! unfolded folded)
        (is (= [[vector-fold] nil nil] (all-folds unfolded)))
        (testing "and one that was unfolded meanwhile doesn't come back"
          (let [folded (error-with)
                again (error-with text text other)]
            (sut/set-folds! (.querySelector unfolded "code") [])
            (sut/take-over-folds! folded unfolded)
            (sut/take-over-folds! again folded)
            (is (not-any? seq (all-folds again)))))))
    (testing "other code gets none"
      (let [changed (error-with other)]
        (sut/take-over-folds! changed drawn-again)
        (is (= [nil] (all-folds changed)))))))

(defn- listeners
  "Returns the listeners that `listen!` adds to the document, by event."
  []
  (let [!listeners (atom {})
        add-listener (.-addEventListener js/document)]
    (set! (.-addEventListener js/document) (fn [event listener] (swap! !listeners assoc event listener)))
    (try
      (sut/listen!)
      @!listeners
      (finally
        (set! (.-addEventListener js/document) add-listener)))))

(deftest found-test
  (let [code (code-element)]
    (sut/set-folds! code [vector-fold map-fold])
    (let [^js folded (.querySelector code ".printed-code-folded")]
      ((get (listeners) "beforematch") #js {:target folded})
      (.removeAttribute folded "hidden"))
    (is (= [[] text] [(sut/folds-of code) (look code)])
        "Text that the view's find found is unfolded, with the folds inside it")))

(defn- shown-while-copying?
  "True when folded text shows during a copy, with the page's selection reaching it, or not."
  [selected?]
  (let [folded #js {}
        query-selector-all (.-querySelectorAll js/document)
        class-list (.. js/document -body -classList)]
    (set! (.-querySelectorAll js/document) (fn [_] #js [folded]))
    (set! js/globalThis.getSelection (fn [] #js {:containsNode (fn [node _] (and selected? (= folded node)))}))
    (try
      ((get (listeners) "copy") #js {})
      (.contains class-list "copying")
      (finally
        (.remove class-list "copying")
        (js-delete js/globalThis "getSelection")
        (set! (.-querySelectorAll js/document) query-selector-all)))))

(deftest copy-test
  (is (shown-while-copying? true)
      "Folded text shows while the browser copies a selection that reaches it")
  (is (not (shown-while-copying? false))
      "Any other copy leaves the folds as they look"))
