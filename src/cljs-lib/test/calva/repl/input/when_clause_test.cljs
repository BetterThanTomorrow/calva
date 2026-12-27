(ns calva.repl.input.when-clause-test
  (:require
   [calva.repl.input.when-clause :as sut]
   [cljs.test :refer-macros [deftest testing is]]))

(defn- holds? [clause context]
  (sut/holds? (sut/parse clause) context))

(deftest holds?-test
  (testing "a missing clause holds"
    (is (holds? nil {}))
    (is (holds? "" {})))
  (testing "a key holds when its value is truthy"
    (is (holds? "calva:replInputFocused" {"calva:replInputFocused" true}))
    (is (not (holds? "calva:replInputFocused" {})))
    (is (not (holds? "calva:replInputFocused" {"calva:replInputFocused" false}))))
  (testing "`!`, `&&` and `||` bind as in VS Code, `&&` before `||`"
    (is (holds? "a && !b || c" {"c" true}))
    (is (holds? "a && !b || c" {"a" true}))
    (is (not (holds? "a && !b || c" {"a" true "b" true})))
    (is (not (holds? "a && (b || c)" {"c" true}))))
  (testing "equality compares with the value, quoted or not"
    (is (holds? "paredit:keyMap == strict" {"paredit:keyMap" "strict"}))
    (is (holds? "editorLangId == 'clojure'" {"editorLangId" "clojure"}))
    (is (holds? "paredit:keyMap != 'strict'" {"paredit:keyMap" "original"}))
    (is (not (holds? "paredit:keyMap =~ /original|strict/" {"paredit:keyMap" "none"})))
    (is (holds? "paredit:keyMap =~ /Original|strict/i" {"paredit:keyMap" "original"})))
  (testing "literals"
    (is (holds? "true" {}))
    (is (not (holds? "false || a" {})))))

(deftest context-keys-test
  (testing "the keys a clause reads"
    (is (= #{"calva:keybindingsEnabled" "config.calva.paredit.hijackVSCodeDefaults" "paredit:keyMap"}
           (sut/context-keys (sut/parse "calva:keybindingsEnabled && (config.calva.paredit.hijackVSCodeDefaults || paredit:keyMap =~ /strict/)"))))))

(defn- known-truth [clause context]
  (sut/known-truth (sut/parse clause) context))

(deftest known-truth-test
  (testing "a missing clause holds"
    (is (true? (known-truth nil {}))))
  (testing "with every key known, the clause holds or it doesn't"
    (is (true? (known-truth "a && b != 'x'" {"a" true "b" "y"})))
    (is (false? (known-truth "a && b != 'x'" {"a" true "b" "x"}))))
  (testing "a key that isn't in the context is unknown, and so is what depends on it"
    (is (nil? (known-truth "a" {})))
    (is (nil? (known-truth "!a" {})))
    (is (nil? (known-truth "a == 'x'" {})))
    (is (nil? (known-truth "a =~ /x/" {})))
    (is (nil? (known-truth "a && b || c" {"a" true "c" false}))))
  (testing "what is known can decide without the unknown"
    (is (false? (known-truth "a && b" {"a" false})))
    (is (true? (known-truth "b || a" {"a" true})))))

(deftest unsupported-operators-test
  (testing "a term with an operator that isn't covered is unknown, and doesn't hold"
    (doseq [clause ["n > 0" "n>0" "a && n >= 1" "k in names" "k not in names" "!(k in names)"]]
      (is (nil? (known-truth clause {"a" true "n" 1 "k" "x"})) clause)
      (is (not (holds? clause {"a" true "n" 1 "k" "x"})) clause)))
  (testing "what is known around it can still decide"
    (is (false? (known-truth "editorTextFocus && resourceExtname in some.exts" {"editorTextFocus" false})))
    (is (false? (known-truth "n > 0 && a" {"a" false})))
    (is (true? (known-truth "k not in names || a == 'x'" {"a" "x"})))
    (is (holds? "n <= 1 || a" {"a" true})))
  (testing "a quoted value can have the operators' characters in it"
    (is (true? (known-truth "a == 'x > y'" {"a" "x > y"})))
    (is (true? (known-truth "a != 'x in y'" {"a" "x"})))))
