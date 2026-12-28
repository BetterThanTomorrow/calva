(ns drag-with-comments)

;; = Drag Sexp Forward/Backward, alt+down and alt+up, with comments
;; https://github.com/BetterThanTomorrow/calva/issues/3073
;;
;; Each case says what to do and what happens. Dragging back restores the case, unless it says
;; otherwise, and so does undo. The comments say which form they belong to. With the cursor in
;; such a comment, the drag does the same as with the cursor on the form.

;; == 1. Forms on the same line
;; On the 1, drag forward. The numbers swap, and the comment stays.

(+ 1 2) ; => 3

;; == 2. Comments above and beside
;; On a, drag forward twice. Both comments follow. At the end of the list, the closing bracket
;; is before the comment.

(let [;; above a
      a 1 ; beside a
      ;; above b
      b 2 ; beside b
      ;; above c
      c 3] ; beside c
  (+ a b c))

;; == 3. A comment beside a form, on two lines
;; On a, drag forward twice. Both lines follow. After the closing bracket they are still aligned.

(let [a 1 ; beside a, first line
          ; beside a, second line
      b 2
      c 3]
  (+ a b c))

;; == 4. Result comments, beside and below
;; Drag any of the forms in both directions. The result follows its form.
;; Dragging the last one past :rcf puts the closing bracket on a line of its own, and it stays there.

(comment
  (inc 1) ; => 2
  (inc 2) ;=> 3
  (inc 3) ;; => 4
  (inc 4)
  ;=> 5
  (inc 5)
  ;;=> 6
  (inc 6)
  ;; => 7
  (inc 7)
  ;; ==> 8
  (inc 8)
  ;; -> 9
  (inc 9)
  ;; --> 10
  (inc 10)
  ;; ⇒ 11
  (inc 11)
  ;; → 12
  :rcf)

;; == 5. Results on several lines
;; On (zipmap [:a :b] ...), drag forward. All the lines of the result follow.

(comment
  (zipmap [:a :b] [1 2])
  ;; =>
  ;; {:a 1
  ;;  :b 2}
  (zipmap [:c :d] [3 4])
  ;; => {:c 3
  ;;     :d 4}
  :rcf)

;; == 6. A result, and then the comment of the next form
;; On (name :a), drag forward. The result follows, and "above b" stays with (name :b).

(comment
  (name :a)
  ;; => "a"
  ;; above b
  (name :b)
  ;; => "b"
  :rcf)

;; == 7. The result of a whole list
;; On inc, drag forward. The result stays, since it belongs to the threading.

(-> 1
    inc
    dec) ; => 1

;; == 8. A comment after the closing brackets
;; On (println :b), drag backward. Its comment follows, and the closing bracket stays last.

(defn foo []
  (println :a) ; beside a
  (println :b)) ; beside b

;; == 9. Commented out code with its result
;; On :a, drag forward. Both comment lines follow.

[;; (above-a 1)
 ;; => 2
 :a
 :b]

;; == 10. Comments below, with a blank line after them
;; On (println :a), drag forward. The comment follows.

(comment
  (println :a)
  ;; below a

  (println :b)
  ;; below b

  :rcf)

;; == 11. A comment below that stays
;; On (println :b), drag backward. The comment stays, since it would end up right above
;; (println :a), and so look like it belongs to that.

(comment
  (println :a)
  (println :b)
  ;; stays here

  :rcf)

;; == 12. Comments beside the function of a call
;; In any of the comments, drag in both directions. Nothing happens.

(list ; beside list
 :a
 :b)

(:require ; beside :require
 ['a.b]
 ['c.d])

;; == 13. Pairs, with commas
;; On :a, drag forward twice. The comments follow the pairs, and the commas stay in their places.

{:a 1, ; beside a
 :b 2, ; beside b
 :c 3} ; beside c

;; == 14. Pairs in cond
;; On (neg? 1), drag forward. The test, the value and both comments move together.

(cond
  ;; above neg
  (neg? 1) :neg ; beside neg
  ;; above pos
  (pos? 1) :pos ; beside pos
  :else :zero)

;; == 15. Code where the comment lands
;; On :b, drag backward. :c gets a line of its own, so that it doesn't end up in the comment.
;; Dragging back restores the order, and :c stays on its own line.

[:a ; beside a
 :b :c]

;; == 16. Semicolons that aren't comments
;; On the string, drag forward twice. "beside the string" is the only comment that follows.

["a string
  ; in the string"  ; beside the string
 \; ; beside the character
 :c]

;; == 17. Top level
;; On (def top-a 1), drag forward. All three comments follow.

;; above top-a
(def top-a 1) ; beside top-a
;; => #'drag-with-comments/top-a

;; above top-b
(def top-b 2) ; beside top-b
;; => #'drag-with-comments/top-b

;; == 18. Comments that belong to no form
;; In "belongs to no form", drag forward until it stops, and then backward until it stops. The
;; comment moves past a line of forms at a time, or a comment, and the code stays the same. At the
;; end, the closing bracket gets a line of its own, and it stays there.

(list
 :a ; beside a

 ;; belongs to no form,
 ;; and has two lines

 ;; above b
 :b :c ; beside c

 ;; another one

 :d) ; beside d

;; == 19. Comments that belong to no form, and pairs
;; In "belongs to no form", drag forward and backward. The comment moves past a pair at a time.

{:a 1

 ;; belongs to no form

 :b
 2
 :c 3}

;; = Metadata
;; A form and its metadata stay together, in drags and in the other structural commands. When the
;; command isn't a drag, the case names it.

;; == 20. Type hints and metadata maps
;; On greeting, drag forward. Its type hint follows, and who keeps its metadata.

(defn greet [^String greeting ^{:doc "Who to greet"} who]
  (str greeting ", " who "!"))

;; == 21. The cursor beside the metadata
;; Right before or right after ^{:doc "b"}, drag forward. b follows, with all of its metadata.

(let [b "b"]
  [^{:doc "b"} ^:private ^String b :c :d])

;; == 22. Metadata on a line of its own
;; On (def meta-a 1), drag forward. The metadata and both comments follow.

;; above meta-a
^{:doc "Metadata for a"}
(def meta-a 1) ; beside meta-a

;; above meta-b
(def meta-b 2) ; beside meta-b

;; == 23. Pairs with metadata
;; On a, drag forward twice. Its type hint, value and comment follow.

(let [^String a "a" ; beside a
      ^{:tag String} b "b"
      c "c"]
  (str a b c))

;; == 24. A comment that belongs to no form, and metadata
;; In "belongs to no form", drag forward twice. The comment moves past the vector together with its
;; metadata, and then past :c.

(list
 :a

 ;; belongs to no form

 ^{:doc "b"} [:b]
 :c
 :d)

;; == 25. Ignored forms with metadata
;; Right before #_, drag forward. The metadata follows, and the vector is still ignored.

(list :a #_^{:doc "b"} [:b] :c)

;; == 26. Kill/Delete Sexp Forward
;; Right before (defn, kill forward. (def after-count-bytes 1) is still there.

(defn count-bytes [^"[B" b]
  (alength b))
(def after-count-bytes 1)

;; == 27. Transpose
;; Between the vectors, transpose. They swap, together with their metadata.

(list ^{:doc "a"} [:a] ^{:doc "b"} [:b])

;; == 28. Raise Sexp
;; Right before or right after (str x), raise. The type hint follows.

(fn [x]
  (when x
    ^String (str x)))

;; == 29. Slurp Sexp Backward and Barf Sexp Backward
;; In the empty vector, slurp backward. The vector gets :a and keeps its metadata. Barfing backward
;; gives :a back.

(list :a ^{:doc "empty"} [] :c)

;; == 30. Slurp Sexp Backward and Barf Sexp Backward, with a reader tag
;; Right before "sv", slurp backward, and then barf backward. The tag stays with the vector.

(comment
  (list :a #java.util.Locale ["sv" "SE"])
  :rcf)

;; == 31. Slurp Sexp Backward and Barf Sexp Backward, in an ignored vector
;; In the empty vector, slurp backward, and then barf backward. The vector is still ignored.

(list :a #_[] :c)

;; == 32. Drag Sexp Backward Up and Drag Sexp Forward Down
;; On :b, drag backward up. It lands before the metadata of the vector. Drag forward down, and it is
;; back in the vector.

(list :a ^{:doc "b and c"} [:b :c] :d)

;; == 33. Toggle Comment
;; On :b, toggle comment twice. The #_ comes before the metadata, and goes away again.

(list :a ^{:doc "b"} [:b] :c)

;; == 34. Commenting out metadata
;; Select from ^{:doc to the end of "1.0"}, and toggle comment. The metadata is commented out, and
;; the vector stays. Undo, and type a semicolon right before ^{:doc. The semicolon gets a line of
;; its own, since the metadata continues on the next line.

(def meta-c
  ^{:doc "Metadata for the vector"
    :added "1.0"}
  [:c])

;; == 35. Format Current Form
;; Remove the spaces before (inc x). Right after ^{:doc "d"}, format the current form. (inc x) gets
;; its indentation back.

(def meta-d
  ^{:doc "d"}
  (fn [x]
    (inc x)))
