(ns calva.repl.webview.styles.output
  "The styles of the page and of the output blocks that are text."
  (:require [garden.stylesheet :as stylesheet]))

(def page
  "The page, its fonts and its output."
  [[":root" {:--calva-output-font-scale 1}]

   [:body {:--calva-output-inset "20px"
           :padding-inline 0}]

   [:#output-scroller {:padding-inline "var(--calva-output-inset)"}
    ;; It takes the focus from printed code's editor on Escape, for the keys that scroll
    [:&:focus {:outline :none}]]
   ;; Over the last pixels of the output, so the end shows a little before the very bottom, also in the scroller
   [:#output-end {:height "4px"
                  :margin-top "-4px"
                  :pointer-events :none}]

   ["pre[data-output-element-type]"
    ".evaluated-code-container pre"
    ".evaluated-code-container code"
    ".output-element-container > pre"
    ".output-element-container > pre > code"
    :.ns-info-container
    {:font-family "var(--vscode-editor-font-family, monospace)"
     :font-size "calc(var(--vscode-editor-font-size, 12px) * var(--calva-output-font-scale, 1))"}]

   [:.output-element-container {:padding-bottom "5px"}]

   ;; Layout skips the output blocks out of view, and remembers their size once laid out. The last ones are
   ;; always laid out, so the end of the output is where auto scrolling looks for it
   ;; Each block lays out on its own in or out of the tail, and the clip of its paint containment leaves room
   ;; for what sits over its edge, like the label of evaluated code
   ["#output > *" {:content-visibility :auto
                   :contain-intrinsic-size "auto 200px"
                   :display :flow-root
                   :overflow-clip-margin "1em"}]
   ["#output > :nth-last-child(-n+10)" {:content-visibility :visible}]

   ;; A run of stdout blocks reads as one block
   ["pre.output-stdout[data-continues]" {:margin-top 0}]
   ["pre.output-stdout:has(+ pre.output-stdout[data-continues])" {:margin-bottom 0}]

   ;; A large result, folded to one line: the start of its first line and its size
   [:pre.output-folded-result {:padding "0.5em 1em"
                               :white-space :nowrap
                               :overflow :hidden
                               :text-overflow :ellipsis
                               :font-family "var(--vscode-editor-font-family, monospace)"
                               :font-size "calc(var(--vscode-editor-font-size, 12px) * var(--calva-output-font-scale, 1))"
                               :color "var(--vscode-editor-foreground)"
                               :background-color "var(--vscode-editor-background)"}]
   [:.output-unfold {:background :none
                     :border :none
                     :padding 0
                     :margin-right "0.5ch"
                     :cursor :pointer
                     :vertical-align :middle}
    [:&:focus-visible {:outline "1px solid var(--vscode-focusBorder)"}]]
   [:.output-folded-chevron {:width "16px"
                             :height "1.4em"
                             :vertical-align :middle
                             :fill "var(--vscode-icon-foreground, #c5c5c5)"}]
   [:.output-folded-size {:margin-left "1ch"
                          :color "var(--vscode-descriptionForeground, #858585)"}]

   ;; What screen readers get while the output is hidden from them, shown to everyone
   [:#output-hidden-note {:margin [[0 0 "1em"]]}
    [:&:empty {:display :none}]
    [:a {:color "var(--vscode-textLink-foreground)"}]]])

(def text
  "Stdout and the wrapping of code."
  [["pre[data-output-element-type=\"stdout\"]"
    "pre[data-output-element-type=\"evalOut\"]"
    "pre[data-output-element-type=\"otherOut\"]"
    "pre[data-output-element-type=\"evalErr\"]"
    "pre[data-output-element-type=\"otherErr\"]"
    {:white-space :pre-wrap
     :overflow-wrap :anywhere}]

   ["pre[data-output-element-type=\"otherOut\"]"
    {:color "var(--vscode-descriptionForeground, #858585)"}]

   ["pre[data-output-element-type=\"evalErr\"]"
    "pre[data-output-element-type=\"otherErr\"]"
    {:color "var(--vscode-errorForeground, #f48771)"}]

   ;; Wrapped as printed code's editor wraps, so its lines stay when it opens
   [:body.word-wrap
    [:code.output-code {:white-space :break-spaces
                        :overflow-wrap :anywhere}]]])

(def code
  "Printed code, in the editor's colors, with its copy button at the top right, and its folds."
  [[:.output-code-block {:position :relative}]

   [:code.output-code {:display :block
                       :overflow-x :auto
                       :padding "1em"
                       :font-family "var(--vscode-editor-font-family, monospace)"
                       :font-size "calc(var(--vscode-editor-font-size, 12px) * var(--calva-output-font-scale, 1))"
                       :color "var(--vscode-editor-foreground)"
                       :background-color "var(--vscode-editor-background)"}
    ;; In the padding at the left, where printed code's editor has it
    [:.printed-code-fold-marker {:position :absolute
                                 :left 0
                                 :width "1em"
                                 :height "1lh"
                                 :display :flex
                                 :align-items :center
                                 :justify-content :center
                                 :cursor :pointer}
     [:svg {:width "0.9em"
            :height "0.9em"
            :fill "var(--vscode-icon-foreground, #c5c5c5)"}]]]

   ;; Folded text takes no room, and is still there for the view's find
   [".printed-code-folded[hidden]" {:display :inline-block
                                    :width 0
                                    :height 0
                                    :overflow :hidden
                                    :vertical-align :baseline}]
   ["body.copying .printed-code-folded[hidden]" {:display :inline
                                                 :content-visibility :visible}]
   [:.printed-code-fold-placeholder {:cursor :pointer}
    ["&::before" {:content "\"…\""
                  :padding [[0 "1px"]]
                  :color "var(--vscode-editor-foldPlaceholderForeground, var(--vscode-descriptionForeground))"}]]])

(def greeting
  "The greeting at the top of the view."
  [[:.output-greeting {:padding [["4px" 0 "20px"]]}
    [:a {:color "var(--vscode-textLink-foreground)"}]
    [:pre {:white-space :pre-wrap
           :overflow-wrap :anywhere}]
    [:img.calva-logo {:display :block
                      :width "120px"
                      :height :auto
                      :margin-top "8px"}]
    [:.keybindings-note
     [:summary {:cursor :pointer}]
     [:code {:overflow-wrap :anywhere}]
     [:li {:display :flex
           :align-items :center
           :gap "0.5em"}]
     [:.output-copy-button {:opacity 1
                            :width "24px"
                            :height "24px"}]
     [:.keybindings-note-read-again {:font-family :inherit
                                     :padding [["4px" "10px"]]
                                     :border :none
                                     :border-radius "2px"
                                     :cursor :pointer
                                     :color "var(--vscode-button-foreground)"
                                     :background-color "var(--vscode-button-background)"}
      [:&:hover {:background-color "var(--vscode-button-hoverBackground)"}]]]]])

(def evaluated-code
  "The evaluated code block, under its label."
  [[:.evaluated-code-container {:border :solid
                                :margin-top "30px"}]

   [:.border-text {:display :block
                   :float :left
                   :clear :left
                   :padding-left "10px"
                   :padding-right "10px"
                   :margin-top "-10px"
                   :margin-left "10px"
                   :background-color "var(--vscode-editor-background)"}]

   [:.evaluated-code-spinner {:width "1em"
                              :height "1em"
                              :margin-left "0.4em"
                              :vertical-align "-0.15em"
                              :fill "var(--vscode-icon-foreground, var(--vscode-foreground))"}]])

(def spinner
  "The spinner of a running evaluation, which turns as VS Code's loading icon does."
  [(stylesheet/at-keyframes "evaluation-spin" [:to {:transform "rotate(360deg)"}])

   [:.evaluation-spinner {:animation [["evaluation-spin" "1s" "cubic-bezier(0.53, 0.21, 0.29, 0.67)" :infinite]]}]])

(def ns-info
  "The badges of who evaluated, in which session and namespace."
  [[:.ns-info-container {:display :flex
                         :align-items :center
                         :gap "4px"
                         :margin-top "14px"
                         :margin-bottom "2px"
                         :line-height 1.2}]

   [:.ns-info-prefix {:color "var(--vscode-editorLineNumber-foreground, #858585)"
                      :margin-right "2px"
                      :font-weight :bold}]

   [:.ns-info-badge {:padding [["1px" "6px"]]
                     :border-radius "2px"
                     :font-size "0.9em"
                     :white-space :nowrap
                     :border [["1px" :solid "var(--vscode-contrastBorder, transparent)"]]}]

   [:.ns-info-who {:background-color "#00bcd4"
                   :color "#000000"
                   :font-weight 500}]

   [:.ns-info-session {:background-color "var(--vscode-badge-background, #4d4d4d)"
                       :color "var(--vscode-badge-foreground, #ffffff)"}]

   [:.ns-info-ns {:background-color "var(--vscode-editor-foreground, #cccccc)"
                  :color "var(--vscode-editor-background, #1e1e1e)"
                  :font-weight 500}]])

(def tooltip
  "The tooltip of the controls."
  [["[interestfor]" {:interest-delay-start "500ms"
                     :interest-delay-end "100ms"}]

   [:.output-tooltip {:position-area :top
                      :position-try-fallbacks :bottom
                      :inset :auto
                      :width :max-content
                      :max-width "calc(100vw - 8px)"
                      :margin "4px"
                      :padding [["4px" "8px"]]
                      :box-sizing :border-box
                      :font-family "var(--vscode-font-family)"
                      :font-size "calc(0.9 * var(--vscode-font-size, 13px) * var(--calva-output-font-scale, 1))"
                      :line-height 1.4
                      :white-space :normal
                      :color "var(--vscode-editorHoverWidget-foreground)"
                      :background-color "var(--vscode-editorHoverWidget-background)"
                      :border [["1px" :solid "var(--vscode-editorHoverWidget-border)"]]
                      :border-radius "3px"
                      :box-shadow [[0 "2px" "8px" "var(--vscode-widget-shadow)"]]}]])
