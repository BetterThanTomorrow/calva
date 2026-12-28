(ns calva.repl.webview.input.keys
  "Which keydowns in an Output view's page to leave to VS Code, matched against the keys of its keybindings:
   the REPL Input's and printed code's single keys that run Calva's commands, and the keys of chords."
  (:require
   [clojure.string :as string]))

(def ^:private modifier-order ["ctrl" "shift" "alt" "meta"])

(def ^:private modifier-names
  {"ctrl" "ctrl" "shift" "shift" "alt" "alt" "option" "alt" "cmd" "meta" "meta" "meta" "win" "meta" "super" "meta"})

(defn- id-of
  [modifiers base]
  (string/join "+" (concat (filter modifiers modifier-order) [base])))

(defn key-id
  "Returns `k`, a key as VS Code's keybindings write it, in lower case and with its modifiers in one order."
  [k]
  (let [parts (string/split (string/lower-case k) #"\+")]
    (id-of (set (keep modifier-names (butlast parts))) (last parts))))

(defn command-keys
  "Returns the extension's `{:keys :chords}` with each key as a `key-id`."
  [command-keys]
  (update-vals command-keys #(into #{} (map key-id) %)))

(def ^:private named-keys
  {"ArrowLeft" "left" "ArrowRight" "right" "ArrowUp" "up" "ArrowDown" "down"
   "Backspace" "backspace" "Delete" "delete" "Enter" "enter" "Tab" "tab" "Escape" "escape"
   "Home" "home" "End" "end" "PageUp" "pageup" "PageDown" "pagedown" "Insert" "insert" " " "space"})

(def ^:private us-code-keys
  {"Backquote" "`" "Minus" "-" "Equal" "=" "BracketLeft" "[" "BracketRight" "]" "Backslash" "\\"
   "Semicolon" ";" "Quote" "'" "Comma" "," "Period" "." "Slash" "/"})

(defn- us-key
  [code]
  (or (get us-code-keys code)
      (some-> (re-matches #"Key([A-Z])" code) second string/lower-case)
      (second (re-matches #"Digit(\d)" code))))

(def ^:private modifier-key?
  #{"Control" "Shift" "Alt" "Meta" "AltGraph" "CapsLock" "Fn" "OS"})

(defn- other-character?
  "True when a key can type another character than the one on it: with Alt held, or on a keyboard layout
   where it types no ASCII letter."
  [{:keys [key alt?]}]
  (or alt?
      (not (re-matches #"[a-zA-Z]" key))))

(defn- event-key-ids
  "The ids a keydown `event` can have in VS Code's keybindings: by the key's name, by the character it
   types, and by its scan code. With Ctrl, Alt or Cmd held, also by its place on a US keyboard, when it can
   type another character than the one on it."
  [{:keys [key code ctrl? shift? alt? meta?] :as event}]
  (let [command-modifiers (cond-> #{}
                            ctrl? (conj "ctrl")
                            alt? (conj "alt")
                            meta? (conj "meta"))
        modifiers (cond-> command-modifiers
                    shift? (conj "shift"))]
    (into #{}
          (comp (remove nil?)
                (map #(id-of modifiers %)))
          [(get named-keys key)
           (when (re-matches #"F\d+" key) (string/lower-case key))
           (when (= 1 (count key)) (string/lower-case key))
           (when (seq code) (str "[" (string/lower-case code) "]"))
           (when (and (seq command-modifiers)
                      (other-character? event))
             (us-key code))])))

(defn keydown-event
  "Returns the DOM's keydown `event` as data."
  [^js event]
  {:key (.-key event)
   :code (.-code event)
   :ctrl? (.-ctrlKey event)
   :shift? (.-shiftKey event)
   :alt? (.-altKey event)
   :meta? (.-metaKey event)
   :composing? (.-isComposing event)
   :at (.-timeStamp event)})

(defn- passed-over?
  "True for keydowns that aren't keys of a keybinding: of a modifier alone, and while composing."
  [{:keys [key composing?]}]
  (or composing?
      (contains? modifier-key? key)))

(defn command-key?
  "True when the editor leaves a keydown `event` to VS Code: one of its command keys `keys`, or of their
   `completion-list-keys` while the `event` comes with the completion list open."
  [{:keys [keys completion-list-keys]} {:keys [completion-list?] :as event}]
  (and (not (passed-over? event))
       (boolean (some (if completion-list? completion-list-keys keys) (event-key-ids event)))))

(def ^:private chord-timeout
  "How many milliseconds VS Code waits for the next key of a chord."
  5000)

(defn chord-keydown
  "Returns `{:cancel? :chord-since}` for a keydown `event`. `:cancel?` when it is a key of a chord: one of the
   `chord-starts`, or the next key within five seconds. `:chord-since` is when the chord that waits for its
   next key after this one started, or nil."
  [chord-starts chord-since {:keys [at] :as event}]
  (cond
    (passed-over? event)
    {:cancel? false :chord-since chord-since}

    (and chord-since
         (< (- at chord-since) chord-timeout))
    {:cancel? true :chord-since nil}

    (some #(contains? chord-starts %) (event-key-ids event))
    {:cancel? true :chord-since at}

    :else
    {:cancel? false :chord-since nil}))
