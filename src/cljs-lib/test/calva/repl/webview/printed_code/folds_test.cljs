(ns calva.repl.webview.printed-code.folds-test
  (:require
   [calva.repl.webview.printed-code.folds :as sut]
   [cljs.test :refer-macros [deftest testing is]]))

;; The painter's brackets of this text, as the extension posts them
(def text "{:a [1\n     2]\n :b #{3}\n :c (f\n    (g))}")

(def brackets
  [[0 1 0] [4 5 1] [13 14 1] [19 21 1] [22 23 1] [28 29 1] [35 36 2] [37 38 2] [38 39 1] [39 40 0]])

(deftest forms-test
  (testing "the text between the brackets of each form, in the order the forms open"
    (is (= [[1 39] [5 13] [21 22] [29 38] [36 37]]
           (sut/forms text brackets))))
  (testing "a close bracket without an open one is left out"
    (is (= [[1 2]] (sut/forms "(a))" [[0 1 0] [2 3 0] [3 4 0]]))))
  (testing "no brackets, no forms"
    (is (= [] (sut/forms "a" nil)))))

(deftest outermost-form-test
  (is (= [1 39] (sut/outermost-form text))
      "A map")
  (is (= [3 7] (sut/outermost-form "\n#{1\n 2}\n"))
      "A set, with whitespace around it")
  (is (= [[4 8] [10 14] [5 9] [8 11]]
         (map sut/outermost-form ["#:a{:b 1}" "#user.Foo{:a 1}" "#js {:a 1}" "#object[a b]"]))
      "A namespaced map, a record, a JS object and an object")
  (is (nil? (sut/outermost-form "{:a 1} {:b 2"))
      "Text that doesn't end with the close bracket of its first")
  (is (nil? (sut/outermost-form "\"{a\n}\""))
      "A string"))

(deftest fold-at-test
  (let [forms (sut/forms text brackets)]
    (is (= [1 39] (sut/fold-at forms 0 6))
        "The first line folds the outermost form that opens on it")
    (is (nil? (sut/fold-at forms 7 14))
        "A line where no form opens has no fold")
    (is (nil? (sut/fold-at forms 15 23))
        "A form that closes on its own line doesn't fold")
    (is (= [29 38] (sut/fold-at forms 24 30))
        "A form that opens at the end of a line folds")
    (is (nil? (sut/fold-at forms 31 40))
        "The last line has no fold")))

(deftest outermost-folds-test
  (is (= [[1 39] [41 50]]
         (sut/outermost-folds [[41 50] [5 13] [36 37] [1 39] [29 38] [44 45]]))
      "The folds that aren't inside another, in the order they open")
  (is (= [] (sut/outermost-folds nil))))

(deftest without-fold-test
  (is (= [[1 39] [5 13]]
         (sut/without-fold [[1 39] [5 13] [29 38] [36 37]] [29 38]))
      "The folds inside the fold go with it"))

(deftest outside-folds-test
  (is (= [1 5 5 13 14]
         (map #(sut/outside-folds [[5 13] [7 9]] %) [1 5 8 13 14]))
      "Inside a fold, the place is where the outermost starts"))

(deftest folded-parts-test
  (testing "a fold is cut out of the parts, and its chevron goes where its line starts"
    (is (= [[:chevron [1 39]] "{" [:folded [1 39] [(subs text 1 39)]] "}"]
           (sut/folded-parts text [text] [[1 39]])))
    (is (= [(subs text 0 24) [:chevron [29 38]] " :c (" [:folded [29 38] [(subs text 29 38)]] ")}"]
           (sut/folded-parts text [text] [[29 38]]))))
  (testing "colored parts keep their classes on both sides of a cut"
    (is (= [[:chevron [2 5]] [:span {:class "a"} "(("]
            [:folded [2 5] [[:span {:class "a"} "x"] "\n" [:span {:class "b"} "y"]]]
            [:span {:class "b"} "))"]]
           (sut/folded-parts "((x\ny))" [[:span {:class "a"} "((x"] "\n" [:span {:class "b"} "y))"]] [[2 5]]))))
  (testing "a fold inside another isn't drawn"
    (is (= (sut/folded-parts text [text] [[1 39]])
           (sut/folded-parts text [text] [[5 13] [1 39] [36 37]]))))
  (testing "folds on one line, as they show, have one chevron"
    (is (= [[:chevron [1 4]] "[" [:folded [1 4] ["1\n2"]] "] [" [:folded [7 10] ["3\n4"]] "]"]
           (sut/folded-parts "[1\n2] [3\n4]" ["[1\n2] [3\n4]"] [[1 4] [7 10]]))))
  (testing "without folds, the parts are as they were"
    (is (= ["a" [:span {:class "b"} "c"]]
           (sut/folded-parts "ac" ["a" [:span {:class "b"} "c"]] nil)))))
