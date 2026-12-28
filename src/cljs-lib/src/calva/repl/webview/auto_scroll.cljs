(ns calva.repl.webview.auto-scroll
  "Auto scrolling in an Output view's page. While it is on, the output scrolls to its end when output is
   appended. It turns off when the user scrolls up with the end of the output out of view, and on again
   when the end comes into view. `#output-end`, an element over the last pixels of the output, marks the
   end.")

(def end-id "output-end")

(defonce ^:private !on? (atom true))

(defonce ^{:private true :doc "Where the page and the output's own scroller were last scrolled to, by the user or the page."}
  !tops (atom {}))

(defn scrolled-up?
  "True when `target` scrolled to `top`, above where `tops` has it last."
  [tops target top]
  (< top (get tops target top)))

(defn after-scroll
  "Returns whether auto scrolling is on after a scroll, from `on?` before it: on when the end of the output
   is in view, off when the scroll went up, else as it was."
  [on? {:keys [up? end-visible?]}]
  (cond
    end-visible? true
    up? false
    :else on?))

(defn- end-visible?
  "True when the end of the output is in the part of the page that shows, with the output's own scroller
   when the REPL Input is below it."
  [^js end]
  (let [scroller (js/document.getElementById "output-scroller")
        bottom (min js/window.innerHeight (.-bottom (.getBoundingClientRect scroller)))]
    (<= (.-top (.getBoundingClientRect end)) bottom)))

(defn- output-scroll-top
  "Returns the scroll position of `target` when it scrolls the output, the page or the output's own
   scroller. Else nil."
  [^js target]
  (cond
    (= target js/document) js/window.scrollY
    (= "output-scroller" (.-id target)) (.-scrollTop target)))

(defn- keep-tops!
  "Keeps where the page has scrolled the output to, so the scroll doesn't read as the user's."
  []
  (let [^js scroller (js/document.getElementById "output-scroller")]
    (swap! !tops assoc scroller (.-scrollTop scroller) js/document js/window.scrollY)))

(defn- scroll-to-end!
  "Scrolls the output to its end, in the page, or in its own scroller when the REPL Input is below it."
  []
  (when-let [^js scroller (js/document.getElementById "output-scroller")]
    (set! (.-scrollTop scroller) (.-scrollHeight scroller))
    (js/scrollTo 0 js/document.documentElement.scrollHeight)
    (keep-tops!)))

(defn scroll-root
  "Returns the element the output scrolls in: its own scroller while the REPL Input is below it, else the
   document."
  []
  (if (.. js/document -body -classList (contains "repl-input-on"))
    (js/document.getElementById "output-scroller")
    js/document))

(defn view-top
  "Returns where the part of the output that shows starts in the window."
  []
  (let [^js root (scroll-root)]
    (if (= root js/document)
      0
      (.-top (.getBoundingClientRect root)))))



(defn set-anchoring!
  "Turns the browser's scroll anchoring off while the view is `following?` arriving output, and on otherwise.
   Blocks above the view change size when they leave the always-laid-out tail of `content-visibility`, and
   anchoring's adjustments would read as scrolling up. Otherwise anchoring keeps the reader's place while
   blocks leave the top, and the view's place while a block unfolds or folds in place."
  [following?]
  (let [value (if following? "none" "")]
    (some-> (js/document.getElementById "output-scroller") .-style (aset "overflowAnchor" value))
    (some-> js/document.documentElement .-style (aset "overflowAnchor" value))))

(def ^:private anchoring-pause-ms
  "How long scroll anchoring stays off after the view last followed arriving output."
  1000)

(defonce ^:private !anchoring-timer (atom nil))

(defn- resume-anchoring!
  []
  (some-> @!anchoring-timer js/clearTimeout)
  (reset! !anchoring-timer nil)
  (set-anchoring! false))

(defn- pause-anchoring!
  "Turns scroll anchoring off, and on again `anchoring-pause-ms` after the last call."
  []
  (set-anchoring! true)
  (some-> @!anchoring-timer js/clearTimeout)
  (reset! !anchoring-timer (js/setTimeout resume-anchoring! anchoring-pause-ms)))

(def ^:private hold-rounds 8)

(defn- scroll-by!
  "Scrolls the output `distance` pixels down, as a scroll of the page's own, and returns true when it moved."
  [distance]
  (let [^js root (scroll-root)
        ^js scroller (if (= root js/document) (.-scrollingElement js/document) root)
        before (.-scrollTop scroller)]
    (set! (.-scrollTop scroller) (+ before distance))
    (keep-tops!)
    (not= before (.-scrollTop scroller))))

(defn hold-place!
  "Scrolls the output until a place in it, with its top at `place-top` in the window, is at `top`. `place-top`
   returns nil when the place doesn't show. The place can move as more of the output is laid out, so this
   measures again after each scroll, a few times, for as long as the output can scroll."
  [top place-top]
  (loop [rounds hold-rounds]
    (let [distance (some-> (place-top) (- top))]
      (when (and distance
                 (<= 1 (abs distance))
                 (pos? rounds)
                 (scroll-by! distance))
        (recur (dec rounds))))))

(defn follow!
  "Scrolls the output to its end while auto scrolling is on, with scroll anchoring off until output has
   stopped arriving for a while."
  []
  (when @!on?
    (pause-anchoring!)
    (scroll-to-end!)))

(defn reveal-end!
  "Turns auto scrolling on, and scrolls the output to its end."
  []
  (reset! !on? true)
  (scroll-to-end!))

(defn stop-following!
  "Turns auto scrolling off, so the view stays where it is as output arrives."
  []
  (reset! !on? false))

(defn- on-scroll
  [^js end ^js event]
  (let [target (.-target event)]
    (when-let [top (output-scroll-top target)]
      (let [[before _] (swap-vals! !tops assoc target top)]
        (swap! !on? after-scroll {:up? (scrolled-up? before target top)
                                  :end-visible? (end-visible? end)})))))

(defn listen!
  "Turns auto scrolling on when the end of the output comes into view, and follows the user's scrolling.
   Scroll anchoring comes back as soon as auto scrolling turns off."
  []
  (add-watch !on? ::anchoring (fn [_ _ was-on? on?]
                                (when (and was-on? (not on?))
                                  (resume-anchoring!))))
  (when-let [end (js/document.getElementById end-id)]
    (.observe (js/IntersectionObserver. (fn [entries]
                                          (when (some #(.-isIntersecting ^js %) entries)
                                            (reset! !on? true)))
                                        #js {:root js/document})
              end)
    (js/document.addEventListener "scroll" #(on-scroll end %) true)))
