(ns calva.repl.webview.app-db
  (:require
   [calva.repl.webview.chords :as chords]
   [calva.repl.webview.images :as images]
   [calva.repl.webview.input.actions :as input-actions]
   [calva.repl.webview.printed-code.actions :as printed-code-actions]
   [calva.repl.webview.stacktrace :as stacktrace]))

(def initial-db
  {:output/last-context nil
   :output/base-font-scale 1.0
   :output/font-size-adjustment 0.0})

(defonce !app-db (atom initial-db))

(defn compute-effective-scale
  [{:output/keys [base-font-scale font-size-adjustment]}]
  (let [base (or base-font-scale 1.0)
        adj (or font-size-adjustment 0.0)
        scale (+ base adj)]
    (-> (max 0.5 (min 1.5 scale))
        (* 100)
        js/Math.round
        (/ 100))))

(defn- result-fxs
  "A result with images, or with data URLs replaced by markers, is appended as both forms:
   `:text` for the image form and the original text as `:raw`. `meta` is kept so relative
   local paths resolve against the producing session's root. Other results are appended colored with
   `ranges`, the extension's highlighting of the text. A result the extension marks `:output/folded?` is appended
   folded."
  [{ranges :output/highlighting brackets :output/brackets folded? :output/folded? :keys [output meta]}]
  (let [{:keys [text images] :as extracted} (if (string? output)
                                               (images/extract-images output)
                                               {:text output :images []})]
    (cond
      (or (seq images)
          (not= text output))
      [[:fx/append-result-with-images (cond-> (assoc extracted :raw output)
                                        meta (assoc :meta meta))]]

      folded?
      [[:fx/append-folded-result output]]

      :else
      [[:fx/append-result output ranges brackets]])))

(defn- message-fxs
  [{command-name :command/name ranges :output/highlighting brackets :output/brackets evaluation-id :meta/evaluation-id
    :keys [output meta] :as payload} category]
  (case command-name
    "show-stdout" (if (seq output)
                    [[:fx/append-stdout output category]]
                    [])
    "show-result" (result-fxs payload)
    "show-evaluated-code" [[:fx/append-evaluated-code {:code output
                                                       :ranges ranges
                                                       :brackets brackets
                                                       :evaluation-id (:meta/evaluation-id meta)}]]
    "evaluation-ended" [[:fx/end-evaluation evaluation-id]]
    []))

(defn- meta-context-key
  [meta]
  (let [{:meta/keys [ns who repl-session-key shadow-build shadow-runtime-id]} meta
        ns (or ns (:ns meta))
        who (or who (:who meta))
        repl-session-key (or repl-session-key (:repl-session-key meta))
        shadow-build (or shadow-build (:shadow-build meta))
        shadow-runtime-id (or shadow-runtime-id (:shadow-runtime-id meta))]
    (when ns [who repl-session-key shadow-build shadow-runtime-id ns])))

(defn- with-context
  "Returns `db` with the context and the evaluation of `meta`, and the effects that show the context when
   it changed, or when a new evaluation starts."
  [db {:meta/keys [evaluation-id] :as meta}]
  (let [context-key (meta-context-key meta)
        new-evaluation? (and (some? evaluation-id)
                             (not= evaluation-id (:output/last-evaluation db)))
        due? (or new-evaluation?
                 (not= context-key (:output/last-context db)))
        db (cond-> db
             (some? evaluation-id) (assoc :output/last-evaluation evaluation-id))]
    (if (and context-key due?)
      [(assoc db :output/last-context context-key) [[:fx/append-ns-info meta]]]
      [db []])))

(defn- handle-output
  [db {:keys [meta output-category] :as payload}]
  (let [[db context-fxs] (with-context db meta)
        category (or output-category "evalOut")]
    {:uf/db db
     :uf/fxs (into context-fxs (message-fxs payload category))}))

(defn- handle-error
  [db {:keys [meta] :as message}]
  (let [[db context-fxs] (with-context db meta)
        {:error/keys [id] :as error} (stacktrace/error-entry message)]
    {:uf/db (assoc-in db [:output/errors id] error)
     :uf/fxs (conj context-fxs [:fx/render-error error])}))

(defn- update-error
  [db id f & args]
  (if-let [error (get-in db [:output/errors id])]
    (let [error (apply f error args)]
      {:uf/db (assoc-in db [:output/errors id] error)
       :uf/fxs [[:fx/render-error error]]})
    {:uf/db db}))

(defn- handle-error-action
  [db action-type payload]
  (case action-type
    :error/ax.toggle
    (update-error db payload stacktrace/toggle-unfolded)

    :error/ax.toggle-cause
    (let [{:error/keys [id] :cause/keys [index]} payload]
      (update-error db id stacktrace/toggle-cause index))

    :error/ax.toggle-flag
    (let [{:error/keys [id] :frame/keys [flag]} payload]
      (update-error db id stacktrace/toggle-flag flag))

    :error/ax.set-frame-filter
    (let [{:error/keys [id frame-filter]} payload]
      (update-error db id assoc :error/frame-filter frame-filter))

    :error/ax.open-frame
    (let [{:frame/keys [file-url line column]} payload]
      {:uf/db db
       :uf/fxs [[:fx/post-to-host {:command "open-frame" :fileUrl file-url :line line :column column}]]})

    :error/ax.copy
    (let [{:error/keys [id]} payload]
      {:uf/db db
       :uf/fxs [[:fx/copy-error-text {:error/id id
                                      :copy/text (stacktrace/filtered-text (get-in db [:output/errors id]))}]]})

    :error/ax.open-java-frame
    (let [{:frame/keys [qualifier line] member :frame/name :error/keys [session-key]} payload]
      {:uf/db db
       :uf/fxs [[:fx/post-to-host {:command "open-java-frame"
                                   :className qualifier
                                   :member member
                                   :line line
                                   :sessionKey session-key}]]})))

(defn- handle-font-action
  [db action-type payload]
  (let [new-db (case action-type
                 :msg/set-base-font-scale
                 (assoc db :output/base-font-scale (:scale payload 1.0))

                 :msg/adjust-font-size
                 (assoc db :output/font-size-adjustment (+ (or (:output/font-size-adjustment db) 0.0)
                                                           (:delta payload 0.1)))

                 :msg/reset-font-size
                 (assoc db :output/font-size-adjustment 0.0))]
    {:uf/db new-db
     :uf/fxs [[:fx/set-font-scale (compute-effective-scale new-db)]]}))

(defn- handle-set-code-theme
  "Sets the color of stack frames' function names and the bracket styles, and colors the printed code again
   when the theme's palette or the bracket settings are other than the page had."
  [db {palette-key :output/palette-key frame-name-color :output/frame-name-color bracket-styles :output/bracket-styles}]
  {:uf/db (assoc db :output/palette-key palette-key)
   :uf/fxs (cond-> [[:fx/set-frame-name-color frame-name-color]
                    [:fx/set-bracket-styles bracket-styles]]
             (and (contains? db :output/palette-key)
                  (not= palette-key (:output/palette-key db))) (conj [:fx/rehighlight-code]))})

(defn- handle-keybindings-note-action
  [db [action-type payload]]
  {:uf/db db
   :uf/fxs (case action-type
             :keybindings-note/ax.set-note [[:fx/render-keybindings-note (:keybindings-note/custom payload)]]
             :keybindings-note/ax.copy-when [[:fx/copy-text payload]]
             :keybindings-note/ax.read-again [[:fx/post-to-host {:command "read-keybindings-again"}]])})

(def ^:private namespace-handlers
  "The handlers of the actions in their own keyword namespaces, by the namespace."
  {"repl-input" #'input-actions/handle-action
   "printed-code" #'printed-code-actions/handle-action
   "chords" #'chords/handle-action
   "keybindings-note" #'handle-keybindings-note-action})

(def ^:private copy-effects
  "The effect of each copy action, which gets the action's payload."
  {:output/ax.copy-stdout :fx/copy-stdout
   :output/ax.copy-image :fx/copy-image
   :output/ax.copy-code :fx/copy-code
   :output/ax.copy-folded-result :fx/copy-folded-result})

(defn- handle-output-block-action
  "Returns what a control of an output block, or the output cap removing blocks, leads to: copying, unfolding a
   folded result and trimming to the cap, or forgetting the errors of removed blocks."
  [db action-type payload]
  (case action-type
    :output/ax.unfold-result
    {:uf/db db
     :uf/fxs [[:fx/unfold-result payload]
              [:fx/trim-output]]}

    :output/ax.errors-removed
    {:uf/db (update db :output/errors #(apply dissoc % (:error/ids payload)))}

    {:uf/db db
     :uf/fxs [[(copy-effects action-type) payload]]}))

(defn handle-action
  [db [action-type payload :as action]]
  (case action-type
    :msg/clear-output-view
    {:uf/db  (-> db
                 (assoc :output/last-context nil)
                 (dissoc :output/errors))
     :uf/fxs [[:printed-code/fx.unmount]
              [:fx/clear-dom]]}

    :msg/output
    (handle-output db payload)

    :msg/error
    (handle-error db payload)

    :msg/error-causes
    (update-error db (:error/id payload) stacktrace/with-causes (:error/causes payload))
    (:error/ax.toggle :error/ax.toggle-cause :error/ax.toggle-flag :error/ax.set-frame-filter
     :error/ax.open-frame :error/ax.open-java-frame :error/ax.copy)
    (handle-error-action db action-type payload)

    (:output/ax.copy-stdout :output/ax.copy-image :output/ax.copy-code :output/ax.copy-folded-result
     :output/ax.unfold-result :output/ax.errors-removed)
    (handle-output-block-action db action-type payload)

    :msg/output-highlighting
    {:uf/db db
     :uf/fxs [[:fx/set-code-highlighting (:output/codes payload)]]}

    :msg/output-semantic-tokens
    {:uf/db db
     :uf/fxs [[:fx/set-semantic-tokens (:output/codes payload)]]}

    :msg/set-image-display
    {:uf/db db
     :uf/fxs [[:fx/set-image-display (:image-display payload)]]}

    :msg/set-accessibility-support
    {:uf/db db
     :uf/fxs [[:fx/set-accessibility-support (select-keys payload [:accessibility-support? :accessibility-page-size
                                                                   :accessibility-note])]]}

    :msg/set-max-output-characters
    {:uf/db db
     :uf/fxs [[:fx/set-max-output-characters (:max-output-characters payload)]
              [:fx/trim-output]]}

    :msg/scroll-to-end
    {:uf/db db
     :uf/fxs [[:fx/scroll-to-end]]}

    :msg/set-code-theme
    (handle-set-code-theme db payload)

    :msg/set-word-wrap
    {:uf/db db
     :uf/fxs [[:fx/set-word-wrap (:word-wrap payload)]
              [:repl-input/fx.set-line-wrapping (:word-wrap payload)]
              [:printed-code/fx.set-line-wrapping (:word-wrap payload)]]}

    (:msg/set-base-font-scale :msg/adjust-font-size :msg/reset-font-size)
    (handle-font-action db action-type payload)

    (if-let [handle (namespace-handlers (namespace action-type))]
      (handle db action)
      {:uf/db db})))
