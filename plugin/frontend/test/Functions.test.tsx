// docs/features/019-functions-tab.md and 022-functions-tree.md: the
// panel's Functions tab, against a real code-source reading SQL functions
// from real function sources.
import React from 'react';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent, { PointerEventsCheckLevel } from '@testing-library/user-event';
import { StyleProvider } from '@ant-design/cssinjs';
import { computeAccessibleName } from 'dom-accessibility-api';
import '../src/index';
import { registeredViews } from './fakes/superset-core';
import { FixtureRepo } from './fixtureRepo';
import { CodeSource } from './codeSource';
import { forwardBackendTo } from './backend';

// As in Panel.test.tsx.
const setupUser = () =>
  userEvent.setup({ pointerEventsCheck: PointerEventsCheckLevel.Never });
const antdStyles = document.createElement('div');
const TOOLTIP_WAIT = { timeout: 3000 };

/** A Java source file of Trino-annotated functions (018), in package
 * `com.example.udf`, with `body` as the class's contents. */
const javaClass = (name: string, body: string, annotations = '') => `
package com.example.udf;

import io.trino.spi.function.*;
import io.trino.spi.type.StandardTypes;

${annotations}
public final class ${name}
{
${body}
}
`;

const DISTANCE = javaClass(
  'DistanceFunctions',
  `
    @ScalarFunction("haversine_km")
    @Description("Great-circle distance in kilometres between two points. Treats the Earth as a sphere.")
    @SqlType(StandardTypes.DOUBLE)
    public static double haversineKm(
            @SqlType(StandardTypes.DOUBLE) double fromLatitude,
            @SqlType(StandardTypes.DOUBLE) double fromLongitude,
            @SqlType(StandardTypes.DOUBLE) double toLatitude,
            @SqlType(StandardTypes.DOUBLE) double toLongitude)
    {
        return 0;
    }
`,
);

const WEIGHTED_AVG = javaClass(
  'WeightedAverageAggregation',
  `
    @InputFunction
    public static void input(
            @AggregationState State state,
            @SqlType(StandardTypes.DOUBLE) double value,
            @SqlType(StandardTypes.DOUBLE) double weight) {}

    @OutputFunction(StandardTypes.DOUBLE)
    public static void output(@AggregationState State state, BlockBuilder out) {}
`,
  `@AggregationFunction(value = "weighted_avg", alias = "wavg")
@Description("The average of values, each counted in proportion to its weight")`,
);

const SESSION_NUMBER = javaClass(
  'SessionNumberFunction',
  '',
  `@WindowFunctionSignature(name = "session_number", returnType = "bigint", argumentTypes = {"timestamp(3)", "bigint"})
@Description("Numbers sessions in time order")`,
);

const FUNCTIONS = {
  'src/DistanceFunctions.java': DISTANCE,
  'src/WeightedAverageAggregation.java': WEIGHTED_AVG,
  'src/SessionNumberFunction.java': SESSION_NUMBER,
};

let repo: FixtureRepo;
let functionRepo: FixtureRepo;
let codeSource: CodeSource;

/** Serves `files` as the examples, with `functions` (Java sources by path)
 * as the only function source, or no function source when it's null.
 * `link` is the source's link template (018), if it has one. */
async function serve(
  files: Record<string, string>,
  functions: Record<string, string> | null = FUNCTIONS,
  { link }: { link?: string } = {},
) {
  repo = new FixtureRepo();
  repo.commit(files);
  functionRepo = new FixtureRepo();
  if (functions) functionRepo.commit(functions);
  codeSource = await CodeSource.start(repo.url, {
    functionSources: functions ? [{ url: functionRepo.url, link }] : [],
  });
  forwardBackendTo(() => codeSource.url);
}

afterEach(async () => {
  await codeSource?.remove();
  repo?.remove();
  functionRepo?.remove();
});

function renderPanel() {
  const view = registeredViews.find(v => v.id === 'quillfern.sql-examples.panel');
  return render(
    <StyleProvider container={antdStyles}>{view!.provider()}</StyleProvider>,
  );
}

const panelOf = (tab: string) => screen.getByRole('tabpanel', { name: tab });

async function openFunctionsTab(user: ReturnType<typeof setupUser>) {
  await user.click(screen.getByRole('tab', { name: 'Functions' }));
  return panelOf('Functions');
}

/** The Functions tab's tree, or null when it shows none. */
const functionList = () => within(panelOf('Functions')).queryByRole('tree');

/** The function rows shown: the tree's items that aren't engines or
 * packages (022), which can be expanded. */
const signatureItems = () => {
  const list = functionList();
  return list
    ? within(list)
        .queryAllByRole('treeitem')
        .filter(item => !item.hasAttribute('aria-expanded'))
    : [];
};

/** The rows' titles, top to bottom: each a signature as a call. */
const rowTitles = () => signatureItems().map(row => computeAccessibleName(row));

/** The rows, top to bottom, by the function each is a signature of. */
const functionRows = () => rowTitles().map(title => title.slice(0, title.indexOf('(')));

/** The first row of the function called `name`. */
const functionRow = (name: string) =>
  signatureItems().filter(row => computeAccessibleName(row).startsWith(`${name}(`))[0];

/** The row titled `title`. */
const signatureRow = (title: string) =>
  signatureItems().find(row => computeAccessibleName(row) === title)!;

test('the panel has Examples and Functions tabs, with Examples first and shown', async () => {
  await serve({ 'a.sql': 'select 1' });

  renderPanel();

  const tabs = screen.getAllByRole('tab');
  expect(tabs.map(tab => computeAccessibleName(tab))).toEqual([
    'Examples',
    'Functions',
  ]);
  expect(tabs[0]).toHaveAttribute('aria-selected', 'true');
  const examples = panelOf('Examples');
  expect(within(examples).getByRole('textbox', { name: 'Search examples' })).toBeInTheDocument();
  expect(await within(examples).findByRole('tree')).toBeInTheDocument();
});

test('the panel has no heading, and Reload comes after the tabs', async () => {
  await serve({ 'a.sql': 'select 1' });
  const user = setupUser();
  renderPanel();

  expect(screen.queryByText('SQL Examples')).toBeNull();
  // Found first: focused, antd adds "Tab 1 of 2" to its name.
  const examplesTab = screen.getByRole('tab', { name: 'Examples' });
  await user.tab();
  expect(examplesTab).toHaveFocus();
  await user.tab();
  expect(screen.getByRole('button', { name: 'Reload' })).toHaveFocus();
});

test('the Functions tab has a row per signature, titled by the signature as a call', async () => {
  await serve(
    { 'a.sql': 'select 1' },
    { ...FUNCTIONS, 'src/CustomerFunctions.java': SPEND_BAND },
  );
  const user = setupUser();
  renderPanel();

  await openFunctionsTab(user);

  await waitFor(() =>
    expect(rowTitles()).toEqual([
      'haversine_km(fromLatitude double, fromLongitude double, toLatitude double, toLongitude double) → double',
      // A window function's arguments have no names, so show their types
      // alone.
      'session_number(timestamp(3), bigint) → bigint',
      'spend_band(spend double) → varchar',
      'spend_band(spend double, low double, high double) → varchar',
      'weighted_avg(value double, weight double) → double',
    ]),
  );
});

test("a row's tooltip marks what may be null in its signature", async () => {
  await serve({ 'a.sql': 'select 1' }, { 'src/CustomerFunctions.java': SPEND_BAND });
  const user = setupUser();
  renderPanel();
  await openFunctionsTab(user);
  await waitFor(() => expect(functionRows()).toContain('spend_band'));

  expect(
    await rowTooltip(user, signatureRow('spend_band(spend double, low double, high double) → varchar')),
  ).toHaveTextContent('spend_band(spend double, low double may be null, high double) → varchar may be null');
});

/** What a user points at in a row: its title, the innermost element
 * holding all of it. (Hovering the row itself doesn't reach the title in
 * jsdom, as moving onto it does in a browser.) */
function titleOf(row: HTMLElement) {
  const title = computeAccessibleName(row);
  const holds = (el: Element) => el.textContent === title;
  return within(row).getByText(
    (_, el) => !!el && holds(el) && !Array.from(el.children).some(holds),
  );
}

/** Hovers a row's title and gives its tooltip. */
async function rowTooltip(user: ReturnType<typeof setupUser>, row: HTMLElement) {
  await user.hover(titleOf(row));
  return screen.findByRole('tooltip', {}, TOOLTIP_WAIT);
}

test("hovering a row shows the whole signature, its description, the function's aliases and its kind", async () => {
  await serve({ 'a.sql': 'select 1' });
  const user = setupUser();
  renderPanel();
  await openFunctionsTab(user);
  await waitFor(() => expect(functionRows()).toContain('weighted_avg'));

  const tooltip = await rowTooltip(user, functionRow('weighted_avg'));

  expect(tooltip).toHaveTextContent('weighted_avg(value double, weight double) → double may be null');
  expect(tooltip).toHaveTextContent('The average of values, each counted in proportion to its weight');
  expect(tooltip).toHaveTextContent('Also called wavg');
  expect(tooltip).toHaveTextContent('Aggregate function');
});

test('a scalar function\'s tooltip names no kind, and one without aliases lists none', async () => {
  await serve({ 'a.sql': 'select 1' });
  const user = setupUser();
  renderPanel();
  await openFunctionsTab(user);
  await waitFor(() => expect(functionRows()).toContain('haversine_km'));

  const tooltip = await rowTooltip(user, functionRow('haversine_km'));

  expect(tooltip).toHaveTextContent(
    'Great-circle distance in kilometres between two points. Treats the Earth as a sphere.',
  );
  expect(tooltip).not.toHaveTextContent(/function$|Also called/);
});

test('the Functions tab shows that functions are loading until they arrive', async () => {
  await serve({ 'a.sql': 'select 1' });
  renderPanel();

  fireEvent.click(screen.getByRole('tab', { name: 'Functions' }));

  expect(within(panelOf('Functions')).getByText('Loading functions…')).toBeInTheDocument();
  await waitFor(() => expect(functionRows()).toHaveLength(3));
  expect(within(panelOf('Functions')).queryByText('Loading functions…')).toBeNull();
});

test('says so when no functions are set up', async () => {
  await serve({ 'a.sql': 'select 1' }, null);
  const user = setupUser();
  renderPanel();

  const panel = await openFunctionsTab(user);

  expect(await within(panel).findByText('No functions are set up')).toBeInTheDocument();
});

/** Makes our backend's functions route answer as it does when code-source
 * is unreachable, while every other route still works. Undone by calling
 * what it returns. */
function failFunctionsRoute(): () => void {
  const forward = window.fetch;
  window.fetch = async (input: RequestInfo | URL, init?: RequestInit) =>
    String(input).includes('/code-source/functions')
      ? new Response(JSON.stringify({ message: 'code-source is unreachable' }), {
          status: 502,
          headers: { 'Content-Type': 'application/json' },
        })
      : forward(input, init);
  return () => {
    window.fetch = forward;
  };
}

test('a failure to load functions is shown with Retry, and the Examples tab still works', async () => {
  await serve({ 'a.sql': 'select 1' });
  const restore = failFunctionsRoute();
  const user = setupUser();
  renderPanel();

  const panel = await openFunctionsTab(user);
  const alert = await within(panel).findByRole('alert');
  expect(alert).toHaveTextContent(/unreachable/i);

  await user.click(screen.getByRole('tab', { name: 'Examples' }));
  expect(await within(panelOf('Examples')).findByRole('treeitem', { name: /a$/ })).toBeInTheDocument();
  expect(within(panelOf('Examples')).queryByRole('alert')).toBeNull();

  restore();
  await openFunctionsTab(user);
  await user.click(within(alert).getByRole('button', { name: /retry/i }));

  await waitFor(() => expect(functionRows()).toHaveLength(3));
});

test('Reload fetches the function catalogue again', async () => {
  await serve({ 'a.sql': 'select 1' }, { 'src/DistanceFunctions.java': DISTANCE });
  const user = setupUser();
  renderPanel();
  await openFunctionsTab(user);
  await waitFor(() => expect(functionRows()).toEqual(['haversine_km']));

  functionRepo.commit(FUNCTIONS);
  await codeSource.refresh();
  expect(functionRows()).toEqual(['haversine_km']); // nothing changes until Reload

  await user.click(screen.getByRole('button', { name: 'Reload' }));

  await waitFor(() =>
    expect(functionRows()).toEqual(['haversine_km', 'session_number', 'weighted_avg']),
  );
});

test("the search shortcut (006) still works from the Functions tab: it shows Examples and focuses the box", async () => {
  await serve({ 'a.sql': 'select 1' });
  const user = setupUser();
  renderPanel();
  await openFunctionsTab(user);

  await user.keyboard('{Control>}{Shift>}S{/Shift}{/Control}');

  expect(screen.getByRole('tab', { name: 'Examples' })).toHaveAttribute('aria-selected', 'true');
  await waitFor(() =>
    expect(screen.getByRole('textbox', { name: 'Search examples' })).toHaveFocus(),
  );
});

// A row's signature and actions.

// Two overloads: the second's description differs from the function's,
// and its result may be null.
const SPEND_BAND = javaClass(
  'CustomerFunctions',
  `
    @Description("The band a customer's total spend falls in")
    @ScalarFunction("spend_band")
    @SqlType(StandardTypes.VARCHAR)
    public static Slice spendBand(@SqlType(StandardTypes.DOUBLE) double spend)
    {
        return null;
    }

    @Description("The band a customer's total spend falls in, with the given thresholds")
    @ScalarFunction("spend_band")
    @SqlNullable
    @SqlType(StandardTypes.VARCHAR)
    public static Slice spendBand(
            @SqlType(StandardTypes.DOUBLE) double spend,
            @SqlNullable @SqlType(StandardTypes.DOUBLE) Double low,
            @SqlType(StandardTypes.DOUBLE) double high)
    {
        return null;
    }
`,
);

/** Opens the Functions tab and waits for the catalogue's rows. */
async function showFunctions(user: ReturnType<typeof setupUser>) {
  await openFunctionsTab(user);
  await waitFor(() => expect(rowTitles().length).toBeGreaterThan(0));
}

test("a signature's tooltip shows its own description where it has one, or else the function's", async () => {
  await serve({ 'a.sql': 'select 1' }, { 'src/CustomerFunctions.java': SPEND_BAND });
  const user = setupUser();
  renderPanel();
  await showFunctions(user);

  expect(
    await rowTooltip(user, signatureRow('spend_band(spend double, low double, high double) → varchar')),
  ).toHaveTextContent("The band a customer's total spend falls in, with the given thresholds");
  await user.unhover(titleOf(functionRow('spend_band')));
  await waitFor(() => expect(screen.queryByRole('tooltip')).toBeNull());

  const first = await rowTooltip(user, signatureRow('spend_band(spend double) → varchar'));
  expect(first).toHaveTextContent("The band a customer's total spend falls in");
  expect(first).not.toHaveTextContent('thresholds');
});

test('View source opens the signature’s link in a new browser tab, when its source has links', async () => {
  await serve(
    { 'a.sql': 'select 1' },
    { 'src/DistanceFunctions.java': DISTANCE },
    { link: 'https://git.example.com/udfs/blob/{commit}/{path}#L{line}' },
  );
  const user = setupUser();
  renderPanel();

  await showFunctions(user);

  const link = within(functionRow('haversine_km')).getByRole('link', { name: 'View source' });
  expect(link.getAttribute('href')).toMatch(
    /^https:\/\/git\.example\.com\/udfs\/blob\/[0-9a-f]{40}\/src\/DistanceFunctions\.java#L\d+$/,
  );
  expect(link).toHaveAttribute('target', '_blank');
});

test('a row has Copy call and Find examples, and no View source when its source has no links', async () => {
  await serve({ 'a.sql': 'select 1' }, { 'src/DistanceFunctions.java': DISTANCE });
  const user = setupUser();
  renderPanel();

  await showFunctions(user);

  const row = functionRow('haversine_km');
  expect(within(row).getByRole('button', { name: 'Copy call' })).toBeInTheDocument();
  expect(within(row).getByRole('button', { name: 'Find examples' })).toBeInTheDocument();
  expect(within(row).queryByRole('link', { name: 'View source' })).toBeNull();
});

const copyCall = (row: HTMLElement) => within(row).getByRole('button', { name: 'Copy call' });

test('Copy call copies a call with the arguments’ names as placeholders, and confirms it', async () => {
  await serve({ 'a.sql': 'select 1' }, { 'src/CustomerFunctions.java': SPEND_BAND });
  const user = setupUser();
  renderPanel();
  await showFunctions(user);

  await user.click(
    copyCall(signatureRow('spend_band(spend double, low double, high double) → varchar')),
  );

  await waitFor(async () =>
    expect(
      (await screen.findAllByRole('tooltip')).some(t => t.textContent === 'Copied'),
    ).toBe(true),
  );
  expect(await navigator.clipboard.readText()).toBe('spend_band(spend, low, high)');
});

test('Copy call uses the types as placeholders for arguments without names', async () => {
  await serve({ 'a.sql': 'select 1' });
  const user = setupUser();
  renderPanel();
  await showFunctions(user);

  await user.click(copyCall(functionRow('session_number')));

  expect(await navigator.clipboard.readText()).toBe('session_number(timestamp(3), bigint)');
});

test('a refused clipboard write is shown', async () => {
  await serve({ 'a.sql': 'select 1' });
  const user = setupUser();
  renderPanel();
  await showFunctions(user);
  jest
    .spyOn(navigator.clipboard, 'writeText')
    .mockRejectedValue(new DOMException('Denied', 'NotAllowedError'));

  await user.click(copyCall(functionRow('haversine_km')));

  expect(await within(panelOf('Functions')).findByRole('alert')).toHaveTextContent(
    /didn't allow copying/i,
  );
});

// The filter.

const filterBox = () =>
  within(panelOf('Functions')).getByRole('textbox', { name: 'Filter functions' });

/** Opens the Functions tab with the catalogue loaded, and types `text` in
 * its filter box. */
async function filterFor(user: ReturnType<typeof setupUser>, text: string) {
  if (!screen.queryByRole('tabpanel', { name: 'Functions' })) await openFunctionsTab(user);
  await waitFor(() => expect(filterBox()).toBeInTheDocument());
  await user.clear(filterBox());
  if (text) await user.type(filterBox(), text);
}

/** The functions shown, or none when nothing matches. */
const shownFunctions = functionRows;

test("the filter matches each word against functions' names, aliases and descriptions, the last as a prefix", async () => {
  await serve({ 'a.sql': 'select 1' });
  const user = setupUser();
  renderPanel();

  await filterFor(user, 'great');
  expect(shownFunctions()).toEqual(['haversine_km']);

  await filterFor(user, 'wav');
  expect(shownFunctions()).toEqual(['weighted_avg']);

  await filterFor(user, 'distance points');
  expect(shownFunctions()).toEqual(['haversine_km']);

  await filterFor(user, 'distance point');
  expect(shownFunctions()).toEqual(['haversine_km']);

  await filterFor(user, 'distanc points');
  expect(shownFunctions()).toEqual([]);
});

test('every word must match, ignoring case, with words split as search splits them', async () => {
  await serve({ 'a.sql': 'select 1' });
  const user = setupUser();
  renderPanel();

  await filterFor(user, 'HaversineKm');
  expect(shownFunctions()).toEqual(['haversine_km']);

  await filterFor(user, 'km sessions');
  expect(shownFunctions()).toEqual([]);
});

test('functions whose name or an alias matched come before those that matched only in their description', async () => {
  const twoFunctions = javaClass(
    'Lengths',
    `
    @ScalarFunction("a_total")
    @Description("Sums each leg's distance")
    @SqlType(StandardTypes.DOUBLE)
    public static double aTotal(@SqlType(StandardTypes.DOUBLE) double leg) { return 0; }

    @ScalarFunction("b_length")
    @Description("Length of a route")
    @SqlType(StandardTypes.DOUBLE)
    public static double bLength(@SqlType(StandardTypes.DOUBLE) double route) { return 0; }

    @ScalarFunction(value = "c_metres", alias = "distance_m")
    @Description("Metres between two points")
    @SqlType(StandardTypes.DOUBLE)
    public static double cMetres(@SqlType(StandardTypes.DOUBLE) double a) { return 0; }

    @ScalarFunction("distance_km")
    @Description("Kilometres between two points")
    @SqlType(StandardTypes.DOUBLE)
    public static double distanceKm(@SqlType(StandardTypes.DOUBLE) double a) { return 0; }
`,
  );
  await serve({ 'a.sql': 'select 1' }, { 'src/Lengths.java': twoFunctions });
  const user = setupUser();
  renderPanel();

  await filterFor(user, 'distance');

  expect(shownFunctions()).toEqual(['c_metres', 'distance_km', 'a_total']);
});

test('the parts that matched are highlighted, in the title and in the tooltip', async () => {
  await serve({ 'a.sql': 'select 1' });
  const user = setupUser();
  renderPanel();

  await filterFor(user, 'wei');

  const marks = (element: HTMLElement) =>
    Array.from(element.querySelectorAll('mark')).map(mark => mark.textContent);
  expect(marks(functionRow('weighted_avg'))).toEqual(['wei']);
  // The description's "weight", in the tooltip.
  expect(marks(await rowTooltip(user, functionRow('weighted_avg')))).toEqual(['wei']);
});

test('says so when no functions match, and Escape in the filter box clears it', async () => {
  await serve({ 'a.sql': 'select 1' });
  const user = setupUser();
  renderPanel();

  await filterFor(user, 'nothing like this');

  expect(within(panelOf('Functions')).getByText('No functions match')).toBeInTheDocument();

  await user.keyboard('{Escape}');

  expect(filterBox()).toHaveValue('');
  expect(filterBox()).toHaveFocus();
  expect(shownFunctions()).toEqual(['haversine_km', 'session_number', 'weighted_avg']);
});

// The keyboard.

const activeFunction = () =>
  functionRows().find(name => functionRow(name).getAttribute('aria-selected') === 'true');

/** The tree's active item, an engine, package or function's row, by its
 * name (a row's is its function's). */
const activeItem = () => {
  const item = within(functionList()!)
    .queryAllByRole('treeitem')
    .find(i => i.getAttribute('aria-selected') === 'true');
  if (!item) return undefined;
  const name = computeAccessibleName(item);
  return item.hasAttribute('aria-expanded') ? name : name.slice(0, name.indexOf('('));
};

// Amended by 022: the tree's engines are items the keys move through too.
test('the list works from the keyboard as the tree does: Up and Down move, Enter copies the call', async () => {
  await serve({ 'a.sql': 'select 1' });
  const user = setupUser();
  renderPanel();
  await filterFor(user, '');
  const list = functionList()!;

  await user.click(filterBox());
  await user.keyboard('{ArrowDown}');
  expect(list).toHaveFocus();
  expect(activeItem()).toBe('Trino');

  await user.keyboard('{ArrowDown}');
  expect(activeFunction()).toBe('haversine_km');

  await user.keyboard('{ArrowDown}{ArrowDown}');
  expect(activeFunction()).toBe('weighted_avg');

  await user.keyboard('{Enter}');
  expect(await navigator.clipboard.readText()).toBe('weighted_avg(value, weight)');

  await user.keyboard('{ArrowUp}{ArrowUp}');
  expect(activeFunction()).toBe('haversine_km');

  await user.keyboard('{ArrowUp}');
  expect(activeItem()).toBe('Trino');

  await user.keyboard('{ArrowUp}');
  expect(filterBox()).toHaveFocus();
});

test('double-clicking a row copies its call', async () => {
  await serve({ 'a.sql': 'select 1' });
  const user = setupUser();
  renderPanel();
  await showFunctions(user);

  await user.dblClick(functionRow('session_number'));

  expect(await navigator.clipboard.readText()).toBe('session_number(timestamp(3), bigint)');
});

test('Down from the last function goes back to the filter box', async () => {
  await serve({ 'a.sql': 'select 1' });
  const user = setupUser();
  renderPanel();
  await filterFor(user, 'wavg');

  // Amended by 022: through its engine first.
  await user.keyboard('{ArrowDown}{ArrowDown}');
  expect(activeFunction()).toBe('weighted_avg');

  await user.keyboard('{ArrowDown}');
  expect(filterBox()).toHaveFocus();
});

test('clicking a function makes it active, so the keys work from it', async () => {
  await serve({ 'a.sql': 'select 1' });
  const user = setupUser();
  renderPanel();
  await filterFor(user, '');

  await user.click(functionRow('session_number'));
  expect(activeFunction()).toBe('session_number');

  await user.keyboard('{ArrowDown}');
  expect(activeFunction()).toBe('weighted_avg');
});

test("moving to a function with the keyboard shows its tooltip", async () => {
  await serve({ 'a.sql': 'select 1' });
  const user = setupUser();
  renderPanel();
  await filterFor(user, 'wavg');

  // Amended by 022: through its engine first.
  await user.keyboard('{ArrowDown}{ArrowDown}');

  expect(await screen.findByRole('tooltip', {}, TOOLTIP_WAIT)).toHaveTextContent(
    'The average of values, each counted in proportion to its weight',
  );
});

// Examples that use a function.

const USES = {
  'by_region.sql': 'select region, weighted_avg(price, qty) from sales group by region',
  'by_month.sql': 'select month, WEIGHTED_AVG(price, qty) from sales group by month',
  'short.sql': 'select wavg(price, qty) from sales',
  'distance.sql': 'select round(price) from sales',
};

/** Hovers a row's Find examples and waits until its tooltip has counted
 * the examples, giving that tooltip's text. */
async function findExamplesTooltip(user: ReturnType<typeof setupUser>, name: string) {
  await user.hover(within(functionRow(name)).getByRole('button', { name: 'Find examples' }));
  let text = '';
  await waitFor(
    () => {
      const tooltip = screen
        .queryAllByRole('tooltip')
        .find(t => t.textContent?.startsWith('Find examples'));
      text = tooltip?.textContent ?? '';
      expect(text).toMatch(/Used in|Not used/);
    },
    TOOLTIP_WAIT,
  );
  return text;
}

test("Find examples's tooltip says how many examples use the function", async () => {
  const { 'short.sql': _, ...byNameOnly } = USES;
  await serve(byNameOnly);
  const user = setupUser();
  renderPanel();
  await showFunctions(user);

  expect(await findExamplesTooltip(user, 'weighted_avg')).toBe('Find examplesUsed in 2 examples');
});

test('when more than one of its names is used, it says how many use each', async () => {
  await serve(USES);
  const user = setupUser();
  renderPanel();
  await showFunctions(user);

  expect(await findExamplesTooltip(user, 'weighted_avg')).toBe(
    'Find examplesUsed in 2 examples as weighted_avg, 1 as wavg',
  );
});

test('a function no example uses says so', async () => {
  await serve(USES);
  const user = setupUser();
  renderPanel();
  await showFunctions(user);

  expect(await findExamplesTooltip(user, 'haversine_km')).toBe(
    'Find examplesNot used in any example yet',
  );
});

const searchBox = () => screen.getByRole('textbox', { name: 'Search examples' });
const chips = () =>
  within(screen.getByRole('group', { name: 'Search filters' }))
    .getAllByRole('button')
    .map(button => button.getAttribute('aria-label'));
const results = () =>
  within(screen.getByRole('group', { name: 'Examples' }))
    .queryAllByRole('option')
    .map(option => computeAccessibleName(option));

test('Find examples searches the Examples tab by the function, in place of the search there was', async () => {
  await serve(USES);
  const user = setupUser();
  renderPanel();
  await user.type(searchBox(), 'region');
  await waitFor(() => expect(results()).toEqual(['by_region']));
  await showFunctions(user);

  await user.click(within(functionRow('weighted_avg')).getByRole('button', { name: 'Find examples' }));

  expect(screen.getByRole('tab', { name: 'Examples' })).toHaveAttribute('aria-selected', 'true');
  expect(searchBox()).toHaveValue('');
  expect(chips()).toEqual(['Remove function WEIGHTED_AVG']);
  await waitFor(() => expect(results()).toEqual(['by_month', 'by_region']));
});

test('once counted, Find examples searches by the name most examples use', async () => {
  await serve({ 'short.sql': USES['short.sql'] });
  const user = setupUser();
  renderPanel();
  await showFunctions(user);
  await findExamplesTooltip(user, 'weighted_avg');

  await user.click(within(functionRow('weighted_avg')).getByRole('button', { name: 'Find examples' }));

  expect(chips()).toEqual(['Remove function WAVG']);
  await waitFor(() => expect(results()).toEqual(['short']));
});

test('Reload counts examples again', async () => {
  const { 'short.sql': _, ...byNameOnly } = USES;
  await serve(byNameOnly);
  const user = setupUser();
  renderPanel();
  await showFunctions(user);
  expect(await findExamplesTooltip(user, 'weighted_avg')).toBe('Find examplesUsed in 2 examples');
  await user.unhover(within(functionRow('weighted_avg')).getByRole('button', { name: 'Find examples' }));

  repo.commit(USES);
  await codeSource.refresh();
  await user.click(screen.getByRole('button', { name: 'Reload' }));
  await waitFor(() => expect(functionRows()).toContain('weighted_avg'));

  expect(await findExamplesTooltip(user, 'weighted_avg')).toBe(
    'Find examplesUsed in 2 examples as weighted_avg, 1 as wavg',
  );
});

// Functions explained where they're named.

const suggestionRow = (name: string) =>
  within(screen.getByRole('group', { name: 'Suggestions' })).getByRole('option', {
    name: (accessibleName: string) => accessibleName.startsWith(`${name},`),
  });

/** Types `word` in the search box and waits for its suggestion `name`. */
async function suggestionFor(user: ReturnType<typeof setupUser>, word: string, name: string) {
  await user.clear(searchBox());
  await user.type(searchBox(), word);
  return waitFor(() => suggestionRow(name));
}

/** Longer than a tooltip's delay (008), so one would have opened. */
async function expectNoTooltip() {
  await new Promise(resolve => setTimeout(resolve, 1200));
  expect(screen.queryByRole('tooltip')).toBeNull();
}

const WAVG_TOOLTIP = [
  'weighted_avg(value double, weight double) → double may be null',
  'The average of values, each counted in proportion to its weight',
];

test("hovering a function's suggestion shows its signatures and description, found by name or alias", async () => {
  await serve(USES);
  const user = setupUser();
  renderPanel();

  await user.hover(await suggestionFor(user, 'wav', 'Function WAVG'));

  const tooltip = await screen.findByRole('tooltip', {}, TOOLTIP_WAIT);
  WAVG_TOOLTIP.forEach(text => expect(tooltip).toHaveTextContent(text));
});

test("a suggestion for a function the catalogue doesn't have shows no tooltip", async () => {
  await serve(USES);
  const user = setupUser();
  renderPanel();

  await user.hover(await suggestionFor(user, 'rou', 'Function ROUND'));

  await expectNoTooltip();
});

test("moving to a function's suggestion with the keyboard shows its tooltip", async () => {
  await serve(USES);
  const user = setupUser();
  renderPanel();
  await suggestionFor(user, 'weigh', 'Function WEIGHTED_AVG');

  await user.keyboard('{ArrowDown}');

  const tooltip = await screen.findByRole('tooltip', {}, TOOLTIP_WAIT);
  WAVG_TOOLTIP.forEach(text => expect(tooltip).toHaveTextContent(text));
});

test("hovering or focusing a function's chip shows its tooltip; other chips show none", async () => {
  await serve(USES);
  const user = setupUser();
  renderPanel();
  await user.click(await suggestionFor(user, 'wav', 'Function WAVG'));
  const chip = await screen.findByText('Function: WAVG');

  await user.hover(chip);
  const tooltip = await screen.findByRole('tooltip', {}, TOOLTIP_WAIT);
  WAVG_TOOLTIP.forEach(text => expect(tooltip).toHaveTextContent(text));
  await user.unhover(chip);
  await waitFor(() => expect(screen.queryByRole('tooltip')).toBeNull());

  screen.getByRole('button', { name: 'Remove function WAVG' }).focus();
  expect(await screen.findByRole('tooltip', {}, TOOLTIP_WAIT)).toHaveTextContent(WAVG_TOOLTIP[1]);
  searchBox().focus();
  await waitFor(() => expect(screen.queryByRole('tooltip')).toBeNull());

  await user.click(await suggestionFor(user, 'rou', 'Function ROUND'));
  await user.hover(await screen.findByText('Function: ROUND'));
  await expectNoTooltip();
});

test('without the catalogue, functions get no tooltips', async () => {
  await serve(USES);
  const restore = failFunctionsRoute();
  const user = setupUser();
  renderPanel();

  await user.hover(await suggestionFor(user, 'wav', 'Function WAVG'));

  await expectNoTooltip();
  restore();
});

// The tree (022): engines, then packages, then rows.

// Liquibase-formatted SQL, as an Oracle function source has it (020).
const ORACLE = {
  'changelog/001-date-utils.sql': `--liquibase formatted sql

--changeset dba:001 endDelimiter:/
CREATE OR REPLACE PACKAGE date_utils AS
  FUNCTION fiscal_year (d IN DATE) RETURN NUMBER;
END date_utils;
/
`,
  'changelog/002-analytics.sql': `--liquibase formatted sql

--changeset dba:002 endDelimiter:/
CREATE OR REPLACE PACKAGE analytics.stats AS
  FUNCTION weighted_avg (p_value IN NUMBER, p_weight IN NUMBER) RETURN NUMBER;
END stats;
/

--changeset dba:003 endDelimiter:/
CREATE OR REPLACE PACKAGE analytics.str_utils AS
  FUNCTION pad_left (s IN VARCHAR2, width IN NUMBER, fill IN VARCHAR2 DEFAULT ' ') RETURN VARCHAR2;
  FUNCTION reverse_str (s IN VARCHAR2) RETURN VARCHAR2 DETERMINISTIC;
END str_utils;
/

--changeset dba:004 endDelimiter:/
CREATE OR REPLACE FUNCTION analytics.legacy_fn (x IN NUMBER) RETURN NUMBER IS
BEGIN
  RETURN x;
END legacy_fn;
/

--changeset dba:005 endDelimiter:/
CREATE OR REPLACE FUNCTION week_start (d IN DATE) RETURN DATE IS
BEGIN
  RETURN TRUNC(d, 'IW');
END week_start;
/
`,
};

let oracleRepo: FixtureRepo | undefined;

afterEach(() => {
  oracleRepo?.remove();
  oracleRepo = undefined;
});

/** Serves `files` as the examples, with two function sources: 019's
 * Trino functions, and `ORACLE`. */
async function serveTwoEngines(files: Record<string, string> = { 'a.sql': 'select 1' }) {
  repo = new FixtureRepo();
  repo.commit(files);
  functionRepo = new FixtureRepo();
  functionRepo.commit(FUNCTIONS);
  oracleRepo = new FixtureRepo();
  oracleRepo.commit(ORACLE);
  codeSource = await CodeSource.start(repo.url, {
    functionSources: [
      { url: functionRepo.url },
      { url: oracleRepo.url, engine: 'oracle' },
    ],
  });
  forwardBackendTo(() => codeSource.url);
}

/** The tree's items as shown, top to bottom, each by its name, indented
 * two spaces a level. */
const treeOutline = () =>
  within(functionList()!)
    .queryAllByRole('treeitem')
    .map(
      item =>
        '  '.repeat(Number(item.getAttribute('aria-level')) - 1) +
        computeAccessibleName(item),
    );

/** The engine or package called `name`. */
const group = (name: string) =>
  within(functionList()!)
    .getAllByRole('treeitem')
    .find(item => item.hasAttribute('aria-expanded') && computeAccessibleName(item) === name)!;

const TWO_ENGINES_AT_START = [
  'Oracle',
  '  date_utils',
  '  analytics.stats',
  '  analytics.str_utils',
  '  week_start(d DATE) → DATE',
  '  analytics.legacy_fn(x NUMBER) → NUMBER',
  'Trino',
  '  haversine_km(fromLatitude double, fromLongitude double, toLatitude double, toLongitude double) → double',
  '  session_number(timestamp(3), bigint) → bigint',
  '  weighted_avg(value double, weight double) → double',
];

test('the tab shows engines, then their packages before their other functions, with packages collapsed', async () => {
  await serveTwoEngines();
  const user = setupUser();
  renderPanel();

  await showFunctions(user);

  expect(treeOutline()).toEqual(TWO_ENGINES_AT_START);
  expect(group('Oracle')).toHaveAttribute('aria-expanded', 'true');
  expect(group('analytics.str_utils')).toHaveAttribute('aria-expanded', 'false');
});

test('the engine level shows with one engine', async () => {
  await serve({ 'a.sql': 'select 1' });
  const user = setupUser();
  renderPanel();

  await showFunctions(user);

  expect(treeOutline()[0]).toBe('Trino');
});

test("a package holds a row per signature, titled by the function's name alone", async () => {
  await serveTwoEngines();
  const user = setupUser();
  renderPanel();
  await showFunctions(user);

  await user.click(group('analytics.str_utils'));

  expect(treeOutline().slice(3, 6)).toEqual([
    '  analytics.str_utils',
    '    pad_left(s VARCHAR2, width NUMBER, fill VARCHAR2) → VARCHAR2',
    '    reverse_str(s VARCHAR2) → VARCHAR2',
  ]);
});

test('groups expand and collapse, and Reload goes back to how they start', async () => {
  await serveTwoEngines();
  const user = setupUser();
  renderPanel();
  await showFunctions(user);

  await user.click(group('date_utils'));
  await user.click(group('Trino'));
  expect(treeOutline()).toEqual([
    ...TWO_ENGINES_AT_START.slice(0, 2),
    '    fiscal_year(d DATE) → NUMBER',
    ...TWO_ENGINES_AT_START.slice(2, 7),
  ]);

  await user.click(screen.getByRole('button', { name: 'Reload' }));

  await waitFor(() => expect(treeOutline()).toEqual(TWO_ENGINES_AT_START));
});

test("a row's tooltip calls it by its full name, and says which arguments are optional", async () => {
  await serveTwoEngines();
  const user = setupUser();
  renderPanel();
  await showFunctions(user);
  await user.click(group('analytics.str_utils'));

  expect(await rowTooltip(user, functionRow('pad_left'))).toHaveTextContent(
    'analytics.str_utils.pad_left(s VARCHAR2 may be null, width NUMBER may be null, fill VARCHAR2 optional may be null) → VARCHAR2 may be null',
  );
});

test('Copy call copies the full name, leaving out arguments that can be left out', async () => {
  await serveTwoEngines();
  const user = setupUser();
  renderPanel();
  await showFunctions(user);
  await user.click(group('analytics.str_utils'));

  await user.click(copyCall(functionRow('pad_left')));
  expect(await navigator.clipboard.readText()).toBe('analytics.str_utils.pad_left(s, width)');

  await user.click(copyCall(functionRow('analytics.legacy_fn')));
  expect(await navigator.clipboard.readText()).toBe('analytics.legacy_fn(x)');
});

test("the filter matches packages' and schemas' words, showing only groups with matches, expanded", async () => {
  await serveTwoEngines();
  const user = setupUser();
  renderPanel();

  await filterFor(user, 'str_utils');
  expect(treeOutline()).toEqual([
    'Oracle',
    '  analytics.str_utils',
    '    pad_left(s VARCHAR2, width NUMBER, fill VARCHAR2) → VARCHAR2',
    '    reverse_str(s VARCHAR2) → VARCHAR2',
  ]);

  await filterFor(user, 'analytics rev');
  expect(treeOutline()).toEqual([
    'Oracle',
    '  analytics.str_utils',
    '    reverse_str(s VARCHAR2) → VARCHAR2',
  ]);

  await filterFor(user, 'analytics');
  expect(treeOutline()).toEqual([
    'Oracle',
    '  analytics.stats',
    '    weighted_avg(p_value NUMBER, p_weight NUMBER) → NUMBER',
    '  analytics.str_utils',
    '    pad_left(s VARCHAR2, width NUMBER, fill VARCHAR2) → VARCHAR2',
    '    reverse_str(s VARCHAR2) → VARCHAR2',
    '  analytics.legacy_fn(x NUMBER) → NUMBER',
  ]);
});

test('clearing the filter puts back the groups that were expanded before', async () => {
  await serveTwoEngines();
  const user = setupUser();
  renderPanel();
  await showFunctions(user);
  await user.click(group('date_utils'));
  await user.click(group('Trino'));
  const before = treeOutline();

  await filterFor(user, 'weighted');
  expect(treeOutline()).toEqual([
    'Oracle',
    '  analytics.stats',
    '    weighted_avg(p_value NUMBER, p_weight NUMBER) → NUMBER',
    'Trino',
    '  weighted_avg(value double, weight double) → double',
  ]);
  await user.keyboard('{Escape}');

  expect(treeOutline()).toEqual(before);
});

test('the tree works from the keyboard: Right and Left expand, collapse and move between levels; Enter toggles a group', async () => {
  await serveTwoEngines();
  const user = setupUser();
  renderPanel();
  await filterFor(user, '');
  await user.click(filterBox());

  await user.keyboard('{ArrowDown}');
  expect(activeItem()).toBe('Oracle');
  await user.keyboard('{ArrowDown}');
  expect(activeItem()).toBe('date_utils');

  await user.keyboard('{ArrowRight}');
  expect(group('date_utils')).toHaveAttribute('aria-expanded', 'true');
  expect(activeItem()).toBe('date_utils');
  await user.keyboard('{ArrowRight}');
  expect(activeItem()).toBe('fiscal_year');

  await user.keyboard('{ArrowLeft}');
  expect(activeItem()).toBe('date_utils');
  await user.keyboard('{ArrowLeft}');
  expect(group('date_utils')).toHaveAttribute('aria-expanded', 'false');
  await user.keyboard('{ArrowLeft}');
  expect(activeItem()).toBe('Oracle');

  await user.keyboard('{Enter}');
  expect(treeOutline().slice(0, 2)).toEqual(['Oracle', 'Trino']);
  await user.keyboard('{Enter}');
  expect(treeOutline()).toEqual(TWO_ENGINES_AT_START);
});

test("a function's suggestion lists every function by that name, with its full name and engine", async () => {
  await serveTwoEngines(USES);
  const user = setupUser();
  renderPanel();

  await user.hover(await suggestionFor(user, 'weigh', 'Function WEIGHTED_AVG'));

  const tooltip = await screen.findByRole('tooltip', {}, TOOLTIP_WAIT);
  expect(tooltip).toHaveTextContent(
    'Oracleanalytics.stats.weighted_avg(p_value NUMBER may be null, p_weight NUMBER may be null) → NUMBER may be null',
  );
  expect(tooltip).toHaveTextContent(
    'Trinoweighted_avg(value double, weight double) → double may be null',
  );
});
