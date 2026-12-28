(ns calva.repl.webview.input.keys-test
  (:require
   [calva.repl.webview.input.keys :as sut]
   [cljs.test :refer-macros [deftest testing is]]))

(deftest key-id-test
  (testing "modifiers in one order, with VS Code's names for the platform's modifier keys"
    (is (= "shift+meta+7" (sut/key-id "shift+cmd+7")))
    (is (= "ctrl+shift+[comma]" (sut/key-id "Shift+Ctrl+[Comma]")))
    (is (= "alt+meta+/" (sut/key-id "cmd+alt+/")))
    (is (= "meta+k" (sut/key-id "win+k")))))

(defn- with-modifiers
  [event]
  (merge {:ctrl? false :shift? false :alt? false :meta? false} event))

(defn- command-key?
  [command-keys event]
  (sut/command-key? (sut/command-keys command-keys) (with-modifiers event)))

(deftest command-key-test
  (let [command-key? (partial command-key? {:keys #{"shift+cmd+7" "shift+[Comma]" "ctrl+w" "backspace" "alt+right"}})]
    (testing "leaves a Calva command's key to VS Code, matched by the key VS Code resolved for the keyboard layout"
      (is (command-key? {:key "/" :code "Digit7" :shift? true :meta? true}))
      (is (command-key? {:key ";" :code "Comma" :shift? true}))
      (is (command-key? {:key "w" :code "KeyW" :ctrl? true}))
      (is (command-key? {:key "Backspace" :code "Backspace"}))
      (is (command-key? {:key "ArrowRight" :code "ArrowRight" :alt? true})))
    (testing "handles the other keys in the editor"
      (is (not (command-key? {:key "w" :code "KeyW"})))
      (is (not (command-key? {:key "ArrowRight" :code "ArrowRight"}))))
    (testing "leaves keys alone while composing"
      (is (not (command-key? {:key "Backspace" :code "Backspace" :composing? true}))))))

(deftest completion-list-test
  (let [command-key? (partial command-key? {:keys #{"tab" "enter" "backspace"}
                                            :completion-list-keys #{"backspace"}})]
    (testing "leaves `tab` and `enter` to VS Code while the completion list is closed"
      (is (command-key? {:key "Tab" :code "Tab"}))
      (is (command-key? {:key "Enter" :code "Enter"})))
    (testing "gives CodeMirror the keys whose bindings step aside while the list is open"
      (is (not (command-key? {:key "Tab" :code "Tab" :completion-list? true})))
      (is (not (command-key? {:key "Enter" :code "Enter" :completion-list? true})))
      (is (command-key? {:key "Backspace" :code "Backspace" :completion-list? true})))))

(deftest keyboard-layout-test
  (testing "a letter is the key that types it, wherever it is on the keyboard"
    (let [command-key? (partial command-key? {:keys #{"cmd+k"}})]
      (is (command-key? {:key "k" :code "KeyN" :meta? true})
          "`k` on a Colemak keyboard")
      (is (not (command-key? {:key "e" :code "KeyK" :meta? true}))
          "`e` on a Colemak keyboard, where a US keyboard has `k`")))
  (testing "a key that types no ASCII letter counts by its place on a US keyboard too"
    (is (command-key? {:keys #{"cmd+k"}} {:key "л" :code "KeyK" :meta? true})
        "A Cyrillic keyboard")
    (is (command-key? {:keys #{"ctrl+alt+c"}} {:key "ç" :code "KeyC" :ctrl? true :alt? true})
        "Alt on a Mac types another character")
    (is (command-key? {:keys #{"alt+k"}} {:key "n" :code "KeyK" :alt? true})
        "With Alt the character can be a letter too")))

(defn- chord-keydown
  "The answer for `event`, a second after 0, with `cmd+k` and `ctrl+alt+c` starting chords."
  [chord-since event]
  (sut/chord-keydown #{"meta+k" "ctrl+alt+c"} chord-since (with-modifiers (merge {:at 1000} event))))

(deftest chord-keydown-test
  (testing "cancels the first key of a chord, and the key after it, whatever it is"
    (is (= {:cancel? true :chord-since 1000}
           (chord-keydown nil {:key "k" :code "KeyK" :meta? true})))
    (is (= {:cancel? true :chord-since nil}
           (chord-keydown 1 {:key "m" :code "KeyM" :meta? true})))
    (is (= {:cancel? true :chord-since nil}
           (chord-keydown 1 {:key "k" :code "KeyK" :meta? true}))
        "The second key doesn't start another chord"))
  (testing "leaves the other keys to the page"
    (is (= {:cancel? false :chord-since nil}
           (chord-keydown nil {:key "m" :code "KeyM" :meta? true})))
    (is (= {:cancel? false :chord-since nil}
           (chord-keydown nil {:key "k" :code "KeyK"}))))
  (testing "a chord whose next key doesn't come within five seconds is over"
    (is (= {:cancel? true :chord-since nil}
           (chord-keydown 1 {:key "x" :code "KeyX" :at 5000})))
    (is (= {:cancel? false :chord-since nil}
           (chord-keydown 1 {:key "x" :code "KeyX" :at 5001})))
    (is (= {:cancel? true :chord-since 5001}
           (chord-keydown 1 {:key "k" :code "KeyK" :meta? true :at 5001}))
        "A new chord can start then"))
  (testing "a modifier alone, and composing, change nothing"
    (is (= {:cancel? false :chord-since 1}
           (chord-keydown 1 {:key "Meta" :code "MetaLeft" :meta? true})))
    (is (= {:cancel? false :chord-since 1}
           (chord-keydown 1 {:key "k" :code "KeyK" :composing? true}))))
  (testing "without any chord starts, as before the extension has sent them, no key is cancelled"
    (is (= {:cancel? false :chord-since nil}
           (sut/chord-keydown nil nil (with-modifiers {:key "k" :code "KeyK" :meta? true :at 1}))))))
