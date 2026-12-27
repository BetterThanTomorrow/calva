(ns calva.repl.webview.printed-code.place-test
  (:require
   [calva.repl.webview.fake-document :as fake-document]
   [calva.repl.webview.printed-code.block-folds :as block-folds]
   [calva.repl.webview.printed-code.place :as sut]
   [cljs.test :refer-macros [deftest is]]))

(def ^:private text "{:a [1\n     2]\n :b 3}")

(defn- text-nodes
  [^js element]
  (mapcat (fn [^js child]
            (if (.-tagName child)
              (text-nodes child)
              [(doto child
                 (aset "data" (.-textContent child))
                 (aset "parentElement" element))]))
          (array-seq (.-childNodes element))))

(defn- fake-range
  "Returns a range whose character has its top at 20 pixels for each line break before it in its node, and at
   1000 when its text is folded, as the browser gives hidden text."
  []
  (let [!start (atom nil)]
    #js {:setStart (fn [node offset] (reset! !start [node offset]))
         :setEnd (fn [_ _])
         :getClientRects (fn []
                           (let [[^js node offset] @!start
                                 lines (count (re-seq #"\n" (subs (.-data node) 0 offset)))]
                             #js [#js {:height 0 :top -1}
                                  #js {:height 15 :top (if (.closest (.-parentElement node) "[hidden]")
                                                         1000
                                                         (* 20 lines))}]))}))

(defn- with-page-text
  "Calls `f` with a document that walks text nodes and measures ranges."
  [f]
  (let [had-filter? (exists? js/NodeFilter)]
    (when-not had-filter?
      (set! js/globalThis.NodeFilter #js {:SHOW_TEXT 4}))
    (set! (.-createTreeWalker js/document)
          (fn [element _]
            (let [!nodes (atom (text-nodes element))]
              #js {:nextNode (fn [] (ffirst (swap-vals! !nodes rest)))})))
    (set! (.-createRange js/document) fake-range)
    (try
      (f)
      (finally
        (js-delete js/document "createTreeWalker")
        (js-delete js/document "createRange")
        (when-not had-filter?
          (js-delete js/globalThis "NodeFilter"))))))

(deftest in-block-test
  (let [code (fake-document/hiccup-element [:code {:class ["output-code"]} text])]
    (with-page-text
      (fn []
        (is (= [0 0 20 40] (map #(sut/in-block code %) [0 6 7 15]))
            "The top of the character after the offset")
        (is (= 40 (sut/in-block code (count text)))
            "At the end, that of the character before it")
        (block-folds/set-folds! code [[5 13]])
        (is (= 0 (sut/in-block code 5))
            "At a fold, that of the bracket before it, and not of the hidden text")
        (is (nil? (sut/in-block code 8))
            "Inside a fold, nothing shows")
        (is (= 0 (sut/in-block (fake-document/hiccup-element [:code "a"]) 1)))
        (is (nil? (sut/in-block (fake-document/hiccup-element [:code ""]) 0))
            "Without text there is no place")))))
