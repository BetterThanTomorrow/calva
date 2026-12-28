(ns calva.repl.webview.auto-scroll-test
  (:require
   [calva.repl.webview.auto-scroll :as sut]
   [calva.repl.webview.fake-document :as fake-document]
   [cljs.test :refer-macros [deftest testing is]]))

(deftest set-anchoring!-test
  (let [scroller (fake-document/hiccup-element [:div {:id "output-scroller"}])
        get-element-by-id (.-getElementById js/document)
        anchoring (fn [] [(.. scroller -style -overflowAnchor) (.. js/document -documentElement -style -overflowAnchor)])]
    (set! (.-getElementById js/document) (fn [id] (when (= "output-scroller" id) scroller)))
    (try
      (sut/set-anchoring! true)
      (is (= ["none" "none"] (anchoring))
          "While following the end, anchoring is off, so its adjustments don't read as scrolling up")
      (sut/set-anchoring! false)
      (is (= ["" ""] (anchoring))
          "Away from the end, anchoring keeps the reader's place")
      (finally
        (set! (.-getElementById js/document) get-element-by-id)))))

(deftest pause-anchoring!-test
  (let [scroller (fake-document/hiccup-element [:div {:id "output-scroller"}])
        get-element-by-id (.-getElementById js/document)
        set-timeout js/setTimeout
        clear-timeout js/clearTimeout
        timers (atom [])
        anchoring #(.. scroller -style -overflowAnchor)]
    (set! (.-getElementById js/document) (fn [id] (when (= "output-scroller" id) scroller)))
    (set! js/setTimeout (fn [f ms] (swap! timers conj [f ms]) (count @timers)))
    (set! js/clearTimeout (fn [_]))
    (try
      (#'sut/pause-anchoring!)
      (is (= "none" (anchoring)) "Anchoring is off while output arrives and the view follows it")
      (#'sut/pause-anchoring!)
      (is (= [1000 1000] (mapv second @timers)) "Each call waits a second again")
      ((first (last @timers)))
      (is (= "" (anchoring)) "Anchoring is back after output stops arriving")
      (finally
        (set! (.-getElementById js/document) get-element-by-id)
        (set! js/setTimeout set-timeout)
        (set! js/clearTimeout clear-timeout)))))

(deftest scrolled-up?-test
  (testing "compares with where the target was last scrolled, by the user or the page"
    (is (true? (sut/scrolled-up? {:page 1000} :page 990)))
    (is (false? (sut/scrolled-up? {:page 1000} :page 1000)))
    (is (false? (sut/scrolled-up? {:page 1000} :page 1200))))
  (testing "doesn't count the first scroll of a target as going up"
    (is (false? (sut/scrolled-up? {} :scroller 10)))))

(deftest after-scroll-test
  (testing "turns auto scrolling off when the user scrolls up from the end of the output"
    (is (false? (sut/after-scroll true {:up? true :end-visible? false}))))
  (testing "keeps auto scrolling on while the end of the output is in view, also when the scroll went up, as when the view grows"
    (is (true? (sut/after-scroll true {:up? true :end-visible? true}))))
  (testing "turns auto scrolling on when a scroll brings the end of the output into view"
    (is (true? (sut/after-scroll false {:up? false :end-visible? true}))))
  (testing "leaves auto scrolling as it was on a scroll down that doesn't reach the end"
    (is (false? (sut/after-scroll false {:up? false :end-visible? false})))
    (is (true? (sut/after-scroll true {:up? false :end-visible? false})))))

(defn- fake-scroller
  "Returns an output scroller, `top` pixels down in the window, that scrolls from 0 to `scroll-max`, starting at
   `scroll-top`."
  [{:keys [top scroll-top scroll-max]}]
  (let [^js scroller (fake-document/hiccup-element [:div {:id "output-scroller"}])
        !scroll-top (atom scroll-top)]
    (js/Object.defineProperty scroller "scrollTop"
                              #js {:get (fn [] @!scroll-top)
                                   :set (fn [to] (reset! !scroll-top (max 0 (min scroll-max to))))})
    (set! (.-getBoundingClientRect scroller) (fn [] #js {:top top}))
    scroller))

(defn- with-scroller
  "Calls `f` with the page's output scroller, as `scroller` describes it for `fake-scroller`, while the REPL
   Input is below the output."
  [scroller f]
  (let [scroller (fake-scroller scroller)
        get-element-by-id (.-getElementById js/document)
        window (when (exists? js/window) js/window)
        class-list (.. js/document -body -classList)]
    (set! (.-getElementById js/document) (fn [id] (when (= "output-scroller" id) scroller)))
    (set! js/globalThis.window #js {:scrollY 0})
    (.add class-list "repl-input-on")
    (try
      (f scroller)
      (finally
        (.remove class-list "repl-input-on")
        (set! (.-getElementById js/document) get-element-by-id)
        (if window
          (set! js/globalThis.window window)
          (js-delete js/globalThis "window"))))))

(deftest hold-place!-test
  (testing "scrolls the output until the place is where it was"
    (with-scroller {:scroll-top 500 :scroll-max 2000}
      (fn [^js scroller]
        (sut/hold-place! 100 #(- 900 (.-scrollTop scroller)))
        (is (= 800 (.-scrollTop scroller)))
        (is (= 800 (get @@#'sut/!tops scroller)) "The scroll is the page's, so it doesn't read as the user's"))))
  (testing "follows a place that moves as more of the output is laid out"
    (with-scroller {:scroll-top 500 :scroll-max 2000}
      (fn [^js scroller]
        (let [place #(if (< (.-scrollTop scroller) 700) 900 1100)]
          (sut/hold-place! 100 #(- (place) (.-scrollTop scroller)))
          (is (= 1000 (.-scrollTop scroller)))))))
  (testing "gives up on a place that never settles"
    (with-scroller {:scroll-top 0 :scroll-max 2000}
      (fn [^js scroller]
        (sut/hold-place! 100 (constantly 110))
        (is (= 80 (.-scrollTop scroller)) "After eight scrolls of ten pixels"))))
  (testing "stops where the output can't scroll farther"
    (with-scroller {:scroll-top 500 :scroll-max 600}
      (fn [^js scroller]
        (let [!measured (atom 0)]
          (sut/hold-place! 100 #(do (swap! !measured inc)
                                    (- 900 (.-scrollTop scroller))))
          (is (= 600 (.-scrollTop scroller)))
          (is (= 2 @!measured) "It measures no more once a scroll doesn't move the output")))))
  (testing "leaves the output where it is"
    (with-scroller {:scroll-top 500 :scroll-max 2000}
      (fn [^js scroller]
        (sut/hold-place! 100 (constantly nil))
        (is (= 500 (.-scrollTop scroller)) "when the place doesn't show")
        (sut/hold-place! 100 (constantly 100.6))
        (is (= 500 (.-scrollTop scroller)) "when the place is less than a pixel off")))))

(deftest view-top-test
  (is (= 0 (sut/view-top))
      "The page scrolls while the REPL Input is off, so the output shows from the top of the window")
  (with-scroller {:top 24}
    (fn [scroller]
      (is (identical? scroller (sut/scroll-root))
          "The output has its own scroller while the REPL Input is below it")
      (is (= 24 (sut/view-top))
          "and shows from its top"))))
