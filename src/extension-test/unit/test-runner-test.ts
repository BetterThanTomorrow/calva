import * as expectLib from 'expect';
import * as cider from '../../nrepl/cider';

describe('test result processing', () => {
  it('handles absent line data nicely', () => {
    const result: cider.TestResult = {
      type: 'pass',
      ns: 'core',
      context: 'ctx',
      index: 0,
      var: 'test',
      message: '',
    };

    expectLib.expect(cider.lineInformation(result)).toBe('');

    expectLib
      .expect(
        cider.lineInformation({
          ...result,
          file: 'socks.clj',
        })
      )
      .toBe(' (socks.clj)');

    expectLib
      .expect(
        cider.lineInformation({
          ...result,
          line: 19,
        })
      )
      .toBe(' (line 19)');

    expectLib
      .expect(
        cider.lineInformation({
          ...result,
          line: 17,
          file: 'tree.clj',
        })
      )
      .toBe(' (tree.clj:17)');
  });

  it('shows a summary', () => {
    expectLib
      .expect(
        cider.summaryMessage({
          ns: 0,
          var: 0,
          test: 0,
          pass: 0,
          fail: 0,
          error: 0,
        })
      )
      .toBe('No tests found. 😱, ns: 0, vars: 0');

    expectLib
      .expect(
        cider.summaryMessage({
          ns: 1,
          var: 1,
          test: 1,
          pass: 1,
          fail: 0,
          error: 0,
        })
      )
      .toBe('1 tests finished, all passing 👍, ns: 1, vars: 1');

    expectLib
      .expect(
        cider.summaryMessage({
          ns: 1,
          var: 2,
          test: 3,
          pass: 4,
          fail: 5,
          error: 6,
        })
      )
      .toBe('3 tests finished, problems found. 😭 errors: 6, failures: 5, ns: 1, vars: 2');
  });

  it('can merge results', () => {
    expectLib.expect(cider.totalSummary([])).toMatchObject({
      test: 0,
      error: 0,
      ns: 0,
      var: 0,
      fail: 0,
      pass: 0,
    });

    expectLib
      .expect(
        cider.totalSummary([
          { test: 0, error: 0, ns: 0, var: 0, fail: 0, pass: 0 },
          { test: 0, error: 0, ns: 0, var: 0, fail: 0, pass: 0 },
        ])
      )
      .toMatchObject({
        test: 0,
        error: 0,
        ns: 0,
        var: 0,
        fail: 0,
        pass: 0,
      });

    expectLib
      .expect(
        cider.totalSummary([
          { test: 1, error: 2, ns: 3, var: 5, fail: 7, pass: 11 },
          { test: 13, error: 17, ns: 19, var: 23, fail: 29, pass: 31 },
        ])
      )
      .toMatchObject({
        test: 14,
        error: 19,
        ns: 22,
        var: 28,
        fail: 36,
        pass: 42,
      });
  });

  it('can produce detailed messages', () => {
    expectLib
      .expect(
        cider.detailedMessage({
          type: 'pass',
          ns: 'core',
          context: 'ctx',
          index: 0,
          var: 'test',
          message: '',
        })
      )
      .toBeUndefined();

    expectLib
      .expect(
        cider.detailedMessage({
          type: 'fail',
          ns: 'core',
          context: 'ctx',
          index: 1,
          expected: 'apple',
          actual: 'orange',
          var: 'test',
          file: 'core.clj',
          line: 7,
          message: 'an extra message',
        })
      )
      .toBe(
        `; FAIL in core/test (core.clj:7):
; ctx: an extra message
; expected:
apple
; actual:
orange`
      );

    expectLib
      .expect(
        cider.detailedMessage({
          type: 'error',
          ns: 'core',
          context: 'ctx',
          index: 1,
          expected: 'apple',
          actual: 'orange',
          var: 'test',
          error: 'shoes fell off',
          file: 'impl.clj',
          line: 9,
          message: 'an extra message',
        })
      )
      .toBe(
        `; ERROR in core/test (impl.clj:9):
; ctx: an extra message
; error: shoes fell off (impl.clj:9)
; expected:
apple`
      );
  });

  it('can produce detailed messages with diffs', () => {
    expectLib.expect(
      cider.detailedMessage({
        type: 'fail',
        ns: 'core',
        context: 'ctx',
        index: 2,
        expected: '{:key1 "value1", :key2 "value2"}',
        actual: '{:key1 "wrongValue", :key2 "value2"}',
        var: 'test',
        file: 'core.clj',
        line: 10,
        message: 'Values do not match',
        diffs: [
          [
            '{:key1 "wrongValue", :key2 "value2"}',
            ['{:key1 "value1", :key2 "value2"}', '{:key1 "wrongValue"}'],
          ],
        ],
      })
    ).toBe(`; FAIL in core/test (core.clj:10):
; ctx: Values do not match
; expected:
{:key1 "value1", :key2 "value2"}
; actual:
{:key1 "wrongValue", :key2 "value2"}
; diff:
- {:key1 "value1", :key2 "value2"}
+ {:key1 "wrongValue"}`);
  });

  it('maps all texts of a result, and leaves the rest as it is', () => {
    const red = (s: string) => `<red>${s}</red>`;
    const withoutRed = (s: string) => s.replace(/<\/?red>/g, '');
    const result = {
      type: 'fail',
      ns: 'core',
      context: [],
      index: 1,
      var: 'test',
      file: 'core.clj',
      line: 7,
      message: red('a message'),
      expected: '(match? {:a [31]} x)',
      actual: `{:a (mismatch (expected 31) (actual ${red('3')}))}`,
      error: red('an error'),
      diffs: [[red('{:a 3}'), [red('{:a [31]}'), '']]],
    } as unknown as cider.TestResult;

    expectLib.expect(cider.mapTexts(result, withoutRed)).toStrictEqual({
      ...result,
      message: 'a message',
      actual: '{:a (mismatch (expected 31) (actual 3))}',
      error: 'an error',
      diffs: [['{:a 3}', ['{:a [31]}', '']]],
    });
    expectLib.expect(result.message).toBe(red('a message'));
  });
});
