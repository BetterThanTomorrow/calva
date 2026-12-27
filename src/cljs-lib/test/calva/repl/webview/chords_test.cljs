(ns calva.repl.webview.chords-test
  (:require
   [calva.repl.webview.chords :as sut]
   [cljs.test :refer-macros [deftest is testing]]))

(defn- element-in
  "An element that is inside what `selector` finds, or in the output, when that is nil."
  [selector]
  #js {:closest #(when (= selector %) #js {})})

(def ^:private output (element-in nil))
(def ^:private printed-code (element-in ".printed-code-editor"))
(def ^:private repl-input (element-in "#repl-input .cm-editor"))

(defn- press!
  "Sends `listener` a keydown of cmd and `k` on `target`, and returns true when it was cancelled."
  [listener target k at]
  (let [!cancelled? (atom false)]
    (listener #js {:target target :key k :code (str "Key" (.toUpperCase k)) :metaKey true :timeStamp at
                   :preventDefault #(reset! !cancelled? true)})
    @!cancelled?))

(defn- listening!
  "Starts listening on fakes of the document and the window, and returns their listeners by event."
  []
  (let [!listeners (atom {})
        target #js {:addEventListener (fn [event listener] (swap! !listeners assoc event listener))}
        globals #js {:document (.-document js/globalThis) :window (.-window js/globalThis)}]
    (try
      (set! (.-document js/globalThis) target)
      (set! (.-window js/globalThis) target)
      (sut/listen!)
      (finally
        (set! (.-document js/globalThis) (.-document globals))
        (set! (.-window js/globalThis) (.-window globals))))
    @!listeners))

(deftest chords-test
  (let [{keydown "keydown" blur "blur"} (listening!)
        press! (partial press! keydown)]
    (sut/exec-effect! nil [:chords/fx.set-chord-starts :output #{"meta+k"}])
    (sut/exec-effect! nil [:chords/fx.set-chord-starts :printed-code #{"meta+j"}])
    (sut/exec-effect! nil [:chords/fx.set-chord-starts :repl-input #{}])
    (testing "both keys of a chord are cancelled, and no other keys"
      (is (= [false true true false]
             (mapv #(press! output %1 %2) ["m" "k" "m" "m"] [1 2 3 4]))))
    (testing "each place has its own chords"
      (is (= [false true true]
             (mapv #(press! printed-code %1 %2) ["k" "j" "m"] [11 12 13])))
      (is (= [false false]
             (mapv #(press! repl-input %1 %2) ["k" "j"] [21 22]))))
    (testing "the page stops waiting for the next key when its window loses the focus"
      (is (press! output "k" 31))
      (blur)
      (is (not (press! output "m" 32))))))

(deftest set-output-chords-test
  (is (= {:uf/db {:a 1} :uf/fxs [[:chords/fx.set-chord-starts :output #{"meta+k"}]]}
         (sut/handle-action {:a 1} [:chords/ax.set-output-chords {:output/chords #{"meta+k"}}]))))
