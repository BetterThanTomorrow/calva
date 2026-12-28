(ns calva.repl.webview.printed-code.folds
  "The folds of printed code, `[from to]` offsets in its text: the fold of each form, from after its open
   bracket to its close bracket, the fold of a line, and a text with folds in it."
  (:require
   [clojure.string :as string]))

(def ^:private closing
  {"(" ")" "[" "]" "{" "}"})

(defn forms
  "Returns the fold `[from to]` of each form in `text`, from after its open bracket to its close bracket, in
   the order the forms open. `brackets` are the painter's `[from to depth]` of the brackets in `text`. A
   bracket like `#{` is one range, opened by its last character."
  [text brackets]
  (loop [[[from to] & more] (sort-by first brackets)
         opens []
         folds []]
    (cond
      (nil? from) (vec (sort-by first folds))
      (closing (subs text (dec to) to)) (recur more (conj opens to) folds)
      (seq opens) (recur more (pop opens) (conj folds [(peek opens) from]))
      :else (recur more opens folds))))

(defn outermost-form
  "Returns the fold `[from to]` of the form that `text` is, when it starts with an open bracket, after
   whitespace and a tag like `#`, `#:a` or `#js `, and ends with its close bracket, or nil."
  [text]
  (when-let [[opening open] (re-find #"^\s*(?:#[^\s()\[\]{}\"]*\s?)?([(\[{])" text)]
    (let [end (count (string/trimr text))]
      (when (= (closing open) (subs text (dec end) end))
        [(count opening) (dec end)]))))

(defn fold-at
  "Returns the fold `[from to]` of the line from `line-start` to `line-end`: of the first of the `forms` that
   opens on the line and closes on a later one, or nil. `forms` are in the order they open."
  [forms line-start line-end]
  (some (fn [[from to :as fold]]
          (when (and (< line-start from) (<= from line-end) (< line-end to))
            fold))
        forms))

(defn- inside?
  "True when the fold `[from to]` is inside the `outer` fold, or the same."
  [[outer-from outer-to] [from to]]
  (<= outer-from from to outer-to))

(defn outermost-folds
  "Returns the `folds` that aren't inside another, in the order they open."
  [folds]
  (reduce (fn [outermost fold]
            (cond-> outermost
              (not (some-> (peek outermost) (inside? fold))) (conj fold)))
          []
          (sort-by (juxt first (comp - second)) folds)))

(defn without-fold
  "Returns the `folds` without `fold` and those inside it."
  [folds fold]
  (into [] (remove #(inside? fold %)) folds))

(defn outside-folds
  "Returns `offset`, or where the outermost of the `folds` around it starts."
  [folds offset]
  (or (some (fn [[from to]]
              (when (< from offset to)
                from))
            (outermost-folds folds))
      offset))

(defn- split-part
  "Returns the first `n` characters of `part`, a text or a span with one, as a part, and the rest as another."
  [part n]
  (if (string? part)
    [(subs part 0 n) (subs part n)]
    (let [[tag attributes text] part]
      [[tag attributes (subs text 0 n)] [tag attributes (subs text n)]])))

(defn- part-length
  [part]
  (count (if (string? part) part (peek part))))

(defn- split-parts
  "Returns the `parts` of the first `n` characters, and the parts after them."
  [parts n]
  (loop [before []
         n n
         [part & more :as parts] parts]
    (cond
      (or (zero? n) (nil? part)) [before parts]
      (<= (part-length part) n) (recur (conj before part) (- n (part-length part)) more)
      :else (let [[start end] (split-part part n)]
              [(conj before start) (cons end more)]))))

(defn- with-line-starts
  "Returns `{:fold :line-start}` for each of the `outermost` folds of `text`, with where the line it folds
   starts, or nil when that line is one that an earlier fold is on."
  [text outermost]
  (let [after-newline (str "\n" text)]
    (map (fn [[_ previous-to] [from :as fold]]
           (let [line-start (string/last-index-of after-newline "\n" from)]
             {:fold fold
              :line-start (when (< (or previous-to -1) line-start)
                            line-start)}))
         (cons nil outermost)
         outermost)))

(defn folded-parts
  "Returns `parts`, those `code-highlight/spans` returns for `text`, with the outermost of the `folds` folded:
   `[:folded fold parts]` for the folded text, and `[:chevron fold]` at the start of its line, one for a line
   with several."
  [text parts folds]
  (let [[drawn _ more]
        (reduce (fn [[drawn position parts] {:keys [fold line-start]}]
                  (let [[from to] fold
                        [before parts] (split-parts parts (- (or line-start from) position))
                        [on-line parts] (split-parts parts (- from (or line-start from)))
                        [folded parts] (split-parts parts (- to from))]
                    [(-> drawn
                         (into before)
                         (into (when line-start [[:chevron fold]]))
                         (into on-line)
                         (conj [:folded fold folded]))
                     to
                     parts]))
                [[] 0 parts]
                (with-line-starts text (outermost-folds folds)))]
    (into drawn more)))
