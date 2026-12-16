# Heading level 1 (H1)

## Heading level 2 (H2)

### Heading level 3 (H3)

#### Heading level 4 (H4)

##### Heading level 5 (H5)

###### Heading level 6 (H6)

## 1. Basic Text Formatting

Here is a standard paragraph with **bold** text (or __bold__), *italic* text (or _italic_), and ***bold and italic*** text (or ___bold and italic___).

You can also use ~~strikethrough~~ text (GFM extension) as well as `inline code` within a sentence.

Here is a forced line break using two spaces at the end of the line:  
This sentence appears on the next line within the same paragraph.

## 2. Lists

### Bulleted list (unordered)

* Main item 1
* Main item 2
  * Sub-item 2.1
  * Sub-item 2.2
    * Sub-sub-item 2.2.1
- Item with a hyphen
+ Item with a plus sign

### Numbered list (ordered)

1. First item
2. Second item
   1. Numbered sub-item A
   2. Numbered sub-item B
9. Third item (automatic numbering: the number below is intentionally `9.`)
4. Fourth item

### Task list (Checklists - GFM)

* [x] Completed task
* [ ] Pending task
  * [x] Completed sub-task
  * [ ] In-progress sub-task

## 3. Blockquotes

> This is a simple blockquote.
> It can span multiple lines.
>
> > This is a nested blockquote inside the first one.
> >
> > * With a list inside.
> > * And a bit of **bold** text.

## 4. Code Blocks

### Indented code (4 spaces)

    function hello() {
        console.log("This is an indented code block");
    }

### Fenced Code Blocks with syntax highlighting

```javascript
// JavaScript example
const calculateSum = (a, b) => {
  return a + b;
};
console.log(`Result: ${calculateSum(5, 3)}`);
```

```python
# Python example
def greet(name: str) -> str:
    return f"Hello, {name}!"

print(greet("world"))
```

```json
{
  "project": "Markdown Test",
  "version": 1.0,
  "active": true,
  "tags": ["markdown", "parser", "test"]
}
```

## 5. Links and Images

### Links

* [Standard link to Example.com](https://www.example.com)
* [Link with tooltip (title)](https://www.example.com "Hover title")
* Autolink (GFM): https://www.example.com
* Automatic email address: test@example.com
* [Reference link][ref-link]

[ref-link]: https://www.example.org "Reference link definition"

### Images (Tests with USK URI and edge cases)

* **Standard inline syntax:**
  ![Flog Activelink](USK@LXR12OyLf3T9FR~65VyOjo3NLUmDmpREtGCBXyl-lpM,2rFgqw5LzJaB1ikLB7hiTM8R1SEzgaqth5g1yQSJ0XI,AQACAAE/flog/3/activelink.png)

* **Inline syntax with hover title:**
  ![Activelink with title](USK@LXR12OyLf3T9FR~65VyOjo3NLUmDmpREtGCBXyl-lpM,2rFgqw5LzJaB1ikLB7hiTM8R1SEzgaqth5g1yQSJ0XI,AQACAAE/flog/3/activelink.png "Freenet Activelink Banner")

* **Destination wrapped in angle brackets (CommonMark recommended for complex URIs):**
  ![Activelink in angle brackets](<USK@LXR12OyLf3T9FR~65VyOjo3NLUmDmpREtGCBXyl-lpM,2rFgqw5LzJaB1ikLB7hiTM8R1SEzgaqth5g1yQSJ0XI,AQACAAE/flog/3/activelink.png> "URI protected by angle brackets")

* **Reference image:**
  ![Reference Activelink][usk-activelink]

[usk-activelink]: USK@LXR12OyLf3T9FR~65VyOjo3NLUmDmpREtGCBXyl-lpM,2rFgqw5LzJaB1ikLB7hiTM8R1SEzgaqth5g1yQSJ0XI,AQACAAE/flog/3/activelink.png "USK Reference"

* **Clickable image (nested inside a link):**
  [![Go to flog](USK@LXR12OyLf3T9FR~65VyOjo3NLUmDmpREtGCBXyl-lpM,2rFgqw5LzJaB1ikLB7hiTM8R1SEzgaqth5g1yQSJ0XI,AQACAAE/flog/3/activelink.png)](USK@LXR12OyLf3T9FR~65VyOjo3NLUmDmpREtGCBXyl-lpM,2rFgqw5LzJaB1ikLB7hiTM8R1SEzgaqth5g1yQSJ0XI,AQACAAE/flog/3/ "Open the flog")

* **Edge cases (complex alt text and raw HTML tag):**
  ![Alt text with \[brackets\] and *emphasis*](USK@LXR12OyLf3T9FR~65VyOjo3NLUmDmpREtGCBXyl-lpM,2rFgqw5LzJaB1ikLB7hiTM8R1SEzgaqth5g1yQSJ0XI,AQACAAE/flog/3/activelink.png)

  <img src="USK@LXR12OyLf3T9FR~65VyOjo3NLUmDmpREtGCBXyl-lpM,2rFgqw5LzJaB1ikLB7hiTM8R1SEzgaqth5g1yQSJ0XI,AQACAAE/flog/3/activelink.png" alt="HTML Activelink" width="120" height="40" />

## 6. Tables (GFM)

| Left-aligned | Centered | Right-aligned | Default |
| :--- | :---: | ---: | ----- |
| Cell 1 | Cell 2 | $100 | Standard text |
| Long text here | **Bold** | $25.50 | *Italic* |
| `Code` | [Link](#) | $0 | ~~Strikethrough~~ |

## 7. Horizontal Rules

Three hyphens:

---

Three asterisks:

***

Three underscores:

___

## 8. Escaping and Special Characters

Here is how to display reserved characters without them being parsed:
\*Escaped asterisks\*
\# Escaped hash
\[Escaped brackets\]
\\ Escaped backslash

Native HTML characters and entities: © &amp; &lt; &gt;

## 9. Footnotes (Common Extension)

Here is a sentence containing a footnote[^1], and another one with a named reference[^long-note].

[^1]: This is the text of the first footnote.
[^long-note]: This is a more detailed footnote.
    It can contain multiple paragraphs if proper indentation is maintained.

## 10. Embedded Raw HTML

Text with <kbd>Ctrl</kbd> + <kbd>C</kbd>, a subscript H<sub>2</sub>O, and a superscript E=mc<sup>2</sup>.