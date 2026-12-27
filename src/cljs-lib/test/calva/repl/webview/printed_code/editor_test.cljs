(ns calva.repl.webview.printed-code.editor-test
  (:require
   [calva.repl.webview.printed-code.editor :as sut]
   [cljs.test :refer [deftest is]]
   [clojure.string :as string]
   ["@codemirror/language" :refer [codeFolding]]
   ["@codemirror/state" :refer [EditorState]]))

(def ^:private text
  "{:a [1\n     [2\n      3]]\n :b [4\n     5]}")

(defn- fold-of
  "Returns the fold from the end of `opening` to the start of `closing` in the text."
  [opening closing]
  [(+ (string/index-of text opening) (count opening)) (string/index-of text closing)])

(defn- view-of
  "Returns what folding needs of an editor view on the text."
  []
  (let [view #js {:state (.create EditorState #js {:doc text :extensions (codeFolding)})}]
    (set! (.-dispatch view) (fn [spec]
                              (set! (.-state view) (.-state (.update (.-state view) spec)))))
    view))

(deftest folds-from-one-editor-to-the-next
  (let [inner (fold-of "[2" "]]")
        outer (fold-of "[1" "]\n :b")
        later (fold-of "[4" "]}")
        view (view-of)]
    (doseq [fold [inner outer later]]
      (#'sut/fold! view [fold]))
    (let [folds (#'sut/folds-in view)
          next-view (view-of)]
      (is (= #{inner outer later} (set folds))
          "An editor has the folds made in it, also a fold in a fold")
      (#'sut/fold! next-view folds)
      (is (= (set folds) (set (#'sut/folds-in next-view)))
          "The next editor folds the same"))))
