(ns calva.repl.input.when-clause
  "Reads VS Code `when` clauses and tells whether they hold in a context. Covers `!`, `&&`, `||`,
   parentheses, `==`, `!=`, `=~` and `true`/`false`, which is nearly all that Calva's keybindings use."
  (:require
   [clojure.string :as string]))

(def ^:private token-re
  #"\s*(\(|\)|&&|\|\||!(?!=)|[^\s()!&|=<>]+(?:\s*=~\s*/(?:\\.|[^/\\])*/[a-z]*|\s*(?:===?|!==?|[<>]=?)\s*(?:'[^']*'|[^\s()&|]+)|\s+(?:not\s+)?in\s+[^\s()&|]+)?)")

(defn- tokens
  [clause]
  (mapv second (re-seq token-re (or clause ""))))

(defn- comparison
  "Returns the `=~`, `==` or `!=` comparison of `token` as an expression, or nil when it is something else."
  [token]
  (let [[_ matched-key pattern flags] (re-matches #"(\S+?)\s*=~\s*/(.*)/([a-z]*)" token)
        [_ compared-key op v] (re-matches #"([^\s<>]+?)\s*(===?|!==?)\s*'?([^']*)'?" token)]
    (cond
      matched-key [:matches matched-key pattern flags]
      op [(if (string/starts-with? op "!") :not= :=) compared-key v])))

(defn- term
  [token]
  (or (comparison token)
      (when (re-find #"[\s<>]" token)
        [:unsupported token])
      (case token
        "true" [:literal true]
        "false" [:literal false]
        [:key token])))

(defn- parse-chain
  "Parses operands with `parse-operand` while `operator` joins them, as `[op & exprs]` when there
   are several. Returns the expression and the tokens left."
  [parse-operand operator op ts]
  (let [[expr ts] (parse-operand ts)]
    (loop [exprs [expr] ts ts]
      (if (= operator (first ts))
        (let [[expr ts] (parse-operand (rest ts))]
          (recur (conj exprs expr) ts))
        [(if (next exprs) (into [op] exprs) expr) ts]))))

(defn parse
  "Returns `clause` as an expression for `holds?` and `known-truth`, or nil when `clause` is empty. A term with
   an operator that isn't covered, such as `>` or `in`, is `:unsupported`, and so is a clause that doesn't read
   to its end."
  [clause]
  (letfn [(parse-or [ts] (parse-chain parse-and "||" :or ts))
          (parse-and [ts] (parse-chain parse-not "&&" :and ts))
          (parse-not [ts]
            (case (first ts)
              "!" (let [[expr ts] (parse-not (rest ts))]
                    [[:not expr] ts])
              "(" (let [[expr ts] (parse-or (rest ts))]
                    [expr (rest ts)])
              [(term (first ts)) (rest ts)]))]
    (when-let [ts (seq (tokens clause))]
      (let [[expr left] (parse-or ts)]
        (if (seq left)
          [:unsupported clause]
          expr)))))

(defn- truthy?
  [v]
  (not (contains? #{nil false "" 0} v)))

(defn- negated
  [truth]
  (when (some? truth)
    (not truth)))

(defn- any-true
  [truths]
  (cond
    (some true? truths) true
    (every? false? truths) false
    :else nil))

(defn- truth
  "Returns whether the parsed clause `expr` holds, `true` or `false`, by `value-of`, a function from context
   keys to values. Returns nil when that depends on a value that is `::unknown`."
  [expr value-of]
  (let [[op & [k operand flags :as args]] expr
        check (fn [pred]
                (let [v (value-of k)]
                  (when (not= ::unknown v)
                    (boolean (pred v)))))]
    (case op
      nil true
      :or (any-true (map #(truth % value-of) args))
      :and (negated (any-true (map #(negated (truth % value-of)) args)))
      :not (negated (truth k value-of))
      :literal k
      :unsupported nil
      :key (check truthy?)
      := (check #(= (str %) operand))
      :not= (check #(not= (str %) operand))
      :matches (check #(and (some? %) (.test (js/RegExp. operand flags) (str %)))))))

(defn holds?
  "True when the parsed clause `expr` holds in `context`, a map from context keys to values, where a key that
   is missing is unset. A missing clause holds."
  [expr context]
  (true? (truth expr #(get context %))))

(defn known-truth
  "Returns whether the parsed clause `expr` holds, `true` or `false`, when `context`, a map from the context
   keys that are known to their values, tells. Otherwise nil."
  [expr context]
  (truth expr #(get context % ::unknown)))

(defn context-keys
  "The context keys the parsed clause `expr` reads."
  [expr]
  (into #{}
        (comp (filter vector?)
              (keep (fn [[op k]] (when (#{:key := :not= :matches} op) k))))
        (tree-seq vector? rest expr)))
