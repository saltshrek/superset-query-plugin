// Words as search splits them (006), for filtering in the panel itself
// (019). The same rules as code-source's Words.kt.

/** A word found in some text: `text` lower-cased, from code point `start`
 * until `end` in the original. */
export type Word = { text: string; start: number; end: number };

const isLetterOrDigit = (c: string) => /[\p{L}\p{Nd}]/u.test(c);
const isUpper = (c: string) => /\p{Lu}/u.test(c);
const isLower = (c: string) => /\p{Ll}/u.test(c);

/**
 * Splits `text` into words. A word is a run of letters and digits. It also
 * ends where lower case changes to upper (`newCustomers`), and before the
 * last capital of a run of capitals followed by lower case (`HTTPServer`).
 * Words are lower-cased one code point at a time, so a word has as many
 * code points as the text it came from.
 */
export function words(text: string): Word[] {
  const chars = Array.from(text);
  const result: Word[] = [];
  const word = (start: number, end: number): Word => ({
    text: chars
      .slice(start, end)
      .map(c => c.toLowerCase())
      .join(''),
    start,
    end,
  });
  let start = -1;
  chars.forEach((c, i) => {
    if (!isLetterOrDigit(c)) {
      if (start >= 0) result.push(word(start, i));
      start = -1;
      return;
    }
    const previous = chars[i - 1];
    const following = chars[i + 1];
    const startsWord =
      start >= 0 &&
      isUpper(c) &&
      (isLower(previous) ||
        (isUpper(previous) && following !== undefined && isLower(following)));
    if (startsWord) {
      result.push(word(start, i));
      start = i;
    }
    if (start < 0) start = i;
  });
  if (start >= 0) result.push(word(start, chars.length));
  return result;
}
