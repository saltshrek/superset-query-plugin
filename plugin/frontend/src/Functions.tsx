// The Functions tab (019): the SQL functions in code-source's function
// catalogue (018), a row for each way of calling one (its signatures),
// with a filter above them. A row is titled by its signature, explains
// the function in its tooltip, and has buttons to copy the call, view its
// source and find examples that use it. Rows are grouped in a tree by the
// engine they run on, then their package (022).
import React, { useEffect, useMemo, useRef, useState } from 'react';
import { Button, Empty, Input, Spin, Tooltip, theme as antdTheme } from 'antd';
import type { InputRef } from 'antd';
import {
  CopyOutlined,
  DatabaseOutlined,
  ExportOutlined,
  FileSearchOutlined,
  FolderOpenOutlined,
  FolderOutlined,
  SearchOutlined,
} from '@ant-design/icons';
import { components, theme } from '@apache-superset/core';
import {
  FunctionValue,
  Match,
  Signature,
  SqlFunction,
  countExamples,
} from './api';
import { copyText } from './clipboard';
import { ActionButton, ActionButtons } from './fileActions';
import {
  FunctionMatch,
  filterFunctions,
  groupFunctions,
} from './functionFilter';
import { highlighted } from './highlight';
import { RowContents } from './rowLabel';
import { words } from './words';

/** The catalogue as the panel has it: fetched when it opens and on Reload. */
export type Catalogue =
  | { status: 'loading' }
  | { status: 'loaded'; functions: SqlFunction[] }
  | { status: 'error'; message: string };

// View source opens a page, so it's a link, looking like the buttons.
const ActionLink = ActionButton.withComponent('a');

// How long Copy call's tooltip says "Copied", as file actions' (004).
const COPIED_MS = 2000;

// Each instance's own prefix for its rows' ids (aria-activedescendant).
let instances = 0;

// Each level of the tree is indented as the Examples tree's are (003).
const TREE_INDENT = 16;

/** Engines by the names analysts know them by (022); one this doesn't
 * know shows by its own name (020). */
const ENGINE_NAMES: Record<string, string> = { trino: 'Trino', oracle: 'Oracle' };

export const engineName = (engine: string) => ENGINE_NAMES[engine] ?? engine;

/** The parts that aren't null, joined as SQL names them. */
const dotted = (...parts: (string | null)[]) =>
  parts.filter((p): p is string => p !== null).join('.');

/** `fn`'s name as it's called: `schema.package.name`, leaving out
 * whichever are null (020). */
export const fullName = (fn: SqlFunction) => dotted(fn.schema, fn.package, fn.name);

/** What a function's kind is called in its tooltip; nothing for scalar,
 * the usual kind. */
const KIND_NAMES: Record<SqlFunction['kind'], string | null> = {
  scalar: null,
  aggregate: 'Aggregate function',
  window: 'Window function',
};

// Rows look like the search results' (013): colours from the same tokens,
// actions shown on hover and on the active row. A little taller than their
// 28px, as a signature is denser to read than a file's name. Engines and
// packages are the Examples tree's 28px, with its large icons (003, 015).
const List = theme.styled.div`
  padding-top: ${({ theme }) => theme.sizeUnit}px;
  &:focus {
    outline: none;
  }
  [role='treeitem'] {
    display: flex;
    align-items: center;
    min-height: 28px;
    padding: ${({ theme }) => theme.sizeUnit}px;
    border-radius: ${({ theme }) => theme.borderRadiusSM}px;
    cursor: pointer;
  }
  [role='treeitem']:hover {
    background: ${({ theme }) => theme.colorBgTextHover};
  }
  .function-group {
    padding-top: 0;
    padding-bottom: 0;
  }
  .group-icon {
    flex: none;
    display: flex;
    font-size: ${({ theme }) => theme.fontSizeLG}px;
    margin-right: ${({ theme }) => theme.sizeUnit}px;
  }
  .package-name {
    font-family: ${({ theme }) => theme.fontFamilyCode};
  }
  &:focus [aria-selected='true'] {
    background: ${({ theme }) => theme.colorBgTextActive};
  }
  [role='treeitem']:hover .file-actions,
  [aria-selected='true'] .file-actions {
    display: flex;
  }
  .call {
    font-family: ${({ theme }) => theme.fontFamilyCode};
  }
  /* The name stands out; the arguments and types are smaller. */
  .call-signature {
    font-size: ${({ theme }) => theme.fontSizeSM}px;
  }
  .call-type {
    color: ${({ theme }) => theme.colorTextSecondary};
  }
  /* Matched words, as in search results (006). */
  mark {
    padding: 0;
    background: none;
    color: ${({ theme }) => theme.colorPrimary};
    font-weight: ${({ theme }) => theme.fontWeightStrong};
  }
`;

// A row's tooltip. Tooltips have their own colours, so quieter parts fade
// rather than taking the theme's secondary text colour; matches are bold.
const RowTooltip = theme.styled.div`
  .call {
    display: block;
    font-family: ${({ theme }) => theme.fontFamilyCode};
    font-size: ${({ theme }) => theme.fontSizeSM}px;
    overflow-wrap: anywhere;
  }
  .call-type,
  .call-note,
  .kind {
    opacity: 0.75;
  }
  .call-note {
    font-family: ${({ theme }) => theme.fontFamily};
    font-style: italic;
  }
  > * + * {
    margin-top: ${({ theme }) => theme.sizeUnit * 2}px;
  }
  code {
    font-family: ${({ theme }) => theme.fontFamilyCode};
  }
  mark {
    padding: 0;
    background: none;
    color: inherit;
    font-weight: ${({ theme }) => theme.fontWeightStrong};
  }
`;

// Functions are one when their engine, schema, package, name and kind
// match (020).
const keyOf = (fn: SqlFunction) =>
  [fn.engine, fn.schema ?? '', fn.package ?? '', fn.name, fn.kind].join('\u0000');

/** `text` with `matches` marked. */
const marked = (text: string, matches: Match[]) => {
  const chars = Array.from(text);
  return highlighted(chars, 0, chars.length, matches);
};

/** `parts` joined with `.`, as SQL names them, with each part's
 * matches moved to where it ends up; parts that are null are left out. */
function joinedMarks(parts: [string | null, Match[]][]): React.ReactNode {
  let text = '';
  const matches: Match[] = [];
  parts.forEach(([part, partMatches]) => {
    if (part === null) return;
    if (text) text += '.';
    const offset = Array.from(text).length;
    partMatches.forEach(m =>
      matches.push({ start: m.start + offset, end: m.end + offset }),
    );
    text += part;
  });
  return marked(text, matches);
}

/** A function's name as its row's title calls it, from where the row is
 * in the tree: within a package, its name alone; outside one, with its
 * schema when it has one (022). The filter's matches marked. */
const nameInTree = (match: FunctionMatch) =>
  match.fn.package !== null
    ? joinedMarks([[match.fn.name, match.name]])
    : joinedMarks([
        [match.fn.schema, match.schema],
        [match.fn.name, match.name],
      ]);

/** A call of `fn` as `signature` takes it, by its full name, its
 * arguments' names as placeholders, or their types where they have none;
 * those that can be left out are (022). What Copy call copies. */
export const callText = (fn: SqlFunction, signature: Signature) =>
  `${fullName(fn)}(${signature.arguments
    .filter(a => !a.optional)
    .map(a => a.name ?? a.type)
    .join(', ')})`;

/** `signature` as text, called `name`, as a row's title shows it (without
 * what's optional or may be null): what names the row. */
export const signatureText = (name: string, signature: Signature) =>
  `${name}(${signature.arguments
    .map(a => `${a.name !== null ? `${a.name} ` : ''}${a.type}`)
    .join(', ')}) → ${signature.returns.type}`;

/** What a tooltip says about an argument or result besides its type:
 * whether it can be left out (022), and whether it may be null (019). */
const Notes = ({ value }: { value: FunctionValue }) => (
  <>
    {value.optional && <span className="call-note"> optional</span>}
    {value.nullable && <span className="call-note"> may be null</span>}
  </>
);

/** `signature` as a call with its arguments' names and types, and its
 * result's type: `name(a double, b double) → double`, marking what's
 * optional and what may be null unless `notes` is false. `name` shows in
 * place of the function's full name (a row's title has its own, which
 * the filter highlights). Styled by its container (`.call`,
 * `.call-signature` for all after the name, `.call-type`, `.call-note`). */
export const Call = ({
  fn,
  signature,
  name = fullName(fn),
  notes = true,
}: {
  fn: SqlFunction;
  signature: Signature;
  name?: React.ReactNode;
  notes?: boolean;
}) => (
  <span className="call">
    {name}
    <span className="call-signature">
      (
      {signature.arguments.map((arg, i) => (
        <React.Fragment key={i}>
          {i > 0 && ', '}
          {arg.name !== null && <>{arg.name} </>}
          <span className="call-type">{arg.type}</span>
          {notes && <Notes value={arg} />}
        </React.Fragment>
      ))}
      ) → <span className="call-type">{signature.returns.type}</span>
      {notes && <Notes value={signature.returns} />}
    </span>
  </span>
);

/** How many examples call a function, by its name and each alias. */
type Usage =
  | { status: 'loading' }
  | { status: 'loaded'; counts: { name: string; files: number }[] }
  | { status: 'failed' };

const examplesText = (files: number) =>
  files === 1 ? '1 example' : `${files} examples`;

/** "Used in 3 examples", or "Used in 3 examples as `a`, 1 as `b`" when
 * more than one of a function's names is used. Nothing when they
 * couldn't be counted: they're a help, not something to report. */
function usageText(usage: Usage | undefined): React.ReactNode {
  if (!usage || usage.status === 'loading') return 'Counting examples…';
  if (usage.status === 'failed') return null;
  const used = usage.counts.filter(c => c.files > 0);
  if (used.length === 0) return 'Not used in any example yet';
  if (used.length === 1) return `Used in ${examplesText(used[0].files)}`;
  return (
    <>
      Used in{' '}
      {used.map((c, i) => (
        <React.Fragment key={c.name}>
          {i > 0 && ', '}
          {i === 0 ? examplesText(c.files) : c.files} as <code>{c.name}</code>
        </React.Fragment>
      ))}
    </>
  );
}

/** The name Find examples searches by: the one most examples use, the
 * function's own when none is counted yet. */
function searchName(fn: SqlFunction, usage: Usage | undefined): string {
  if (usage?.status !== 'loaded') return fn.name;
  return usage.counts.reduce((best, c) => (c.files > best.files ? c : best)).name;
}

/** What one row stands for: a signature of a function the filter kept. */
type Row = { match: FunctionMatch; signature: Signature; key: string };

/** An item of the tree as shown, top to bottom: an engine or package, or
 * a function's row. `level` is from 1, the engines'. `parent` is the
 * group it's in, by key. */
type Item =
  | {
      type: 'group';
      key: string;
      level: number;
      parent: string | null;
      /** What names it, to assistive technology. */
      label: string;
      title: React.ReactNode;
      icon: React.ReactNode;
      expanded: boolean;
    }
  | { type: 'row'; key: string; level: number; parent: string; row: Row };

/** Which groups the analyst has opened or closed, from how they start:
 * engines expanded, packages collapsed (022). While filtering, every
 * group shown starts expanded, and what's toggled then is kept apart, for
 * as long as the filter is the same, so clearing it puts back what was
 * expanded before. */
type Toggled = { unfiltered: Set<string>; filtered: { text: string; keys: Set<string> } };

const NOTHING_TOGGLED = (): Toggled => ({
  unfiltered: new Set(),
  filtered: { text: '', keys: new Set() },
});

/** A row's tooltip: the whole signature (its title may be cut), what it
 * does, the function's aliases and kind. */
const RowExplanation = ({ row }: { row: Row }) => {
  const { fn } = row.match;
  const description = row.signature.description ?? fn.description;
  const kind = KIND_NAMES[fn.kind];
  return (
    <RowTooltip>
      <Call fn={fn} signature={row.signature} />
      {description && (
        <div>
          {description === fn.description
            ? marked(description, row.match.description)
            : description}
        </div>
      )}
      {fn.aliases.length > 0 && (
        <div>
          Also called{' '}
          {fn.aliases.map((alias, i) => (
            <React.Fragment key={alias}>
              {i > 0 && ', '}
              <code>{marked(alias, row.match.aliases[i] ?? [])}</code>
            </React.Fragment>
          ))}
        </div>
      )}
      {kind && <div className="kind">{kind}</div>}
    </RowTooltip>
  );
};

/** A row's buttons: Copy call, View source (when it has a link) and Find
 * examples, whose tooltip counts them. */
const RowActions = ({
  row,
  copied,
  usage,
  onCopy,
  onCount,
  onFind,
}: {
  row: Row;
  copied: boolean;
  usage: Usage | undefined;
  onCopy: () => void;
  onCount: () => void;
  onFind: (name: string) => void;
}) => {
  const { fn } = row.match;
  const count = usageText(usage);
  // Clicks on an action mustn't also select the row, nor keys used on one
  // move through the list.
  const stop = (e: React.SyntheticEvent) => e.stopPropagation();
  return (
    <ActionButtons
      className="file-actions"
      onClick={stop}
      onDoubleClick={stop}
      onKeyDown={stop}
    >
      <Tooltip title={copied ? 'Copied' : 'Copy call'}>
        <ActionButton type="button" aria-label="Copy call" onClick={onCopy}>
          <CopyOutlined />
        </ActionButton>
      </Tooltip>
      {row.signature.link && (
        <Tooltip title="View source">
          <ActionLink
            href={row.signature.link}
            target="_blank"
            rel="noopener noreferrer"
            aria-label="View source"
          >
            <ExportOutlined />
          </ActionLink>
        </Tooltip>
      )}
      <Tooltip
        title={
          <>
            <div>Find examples</div>
            {count && <div>{count}</div>}
          </>
        }
        onOpenChange={open => open && onCount()}
      >
        <ActionButton
          type="button"
          aria-label="Find examples"
          onClick={() => onFind(searchName(fn, usage))}
        >
          <FileSearchOutlined />
        </ActionButton>
      </Tooltip>
    </ActionButtons>
  );
};

export const Functions = ({
  catalogue,
  onRetry,
  onSearchFunction,
}: {
  catalogue: Catalogue;
  onRetry: () => void;
  /** Called with a function's name (or alias) to find examples by. */
  onSearchFunction: (name: string) => void;
}) => {
  const { token } = antdTheme.useToken();
  const [filterText, setFilterText] = useState('');
  // The item the keyboard moves from, by key.
  const [activeKey, setActiveKey] = useState<string | null>(null);
  const [toggled, setToggled] = useState<Toggled>(NOTHING_TOGGLED);
  // Whether the keyboard moved to the active row, so its tooltip shows.
  const [byKeyboard, setByKeyboard] = useState(false);
  const [copied, setCopied] = useState<string | null>(null);
  const [copyError, setCopyError] = useState<string | null>(null);
  const [idPrefix] = useState(() => `sql-examples-functions-${(instances += 1)}`);
  const filterBox = useRef<InputRef>(null);
  const list = useRef<HTMLDivElement>(null);
  const copiedTimer = useRef<ReturnType<typeof setTimeout>>();
  const mounted = useRef(true);
  // Example counts, by function, counted when first asked for against the
  // catalogue they're kept for: Reload counts again.
  const [usage, setUsage] = useState<Record<string, Usage>>({});
  const counted = useRef<{ catalogue: Catalogue; keys: Set<string> }>({
    catalogue,
    keys: new Set(),
  });

  useEffect(
    () => () => {
      mounted.current = false;
      clearTimeout(copiedTimer.current);
    },
    [],
  );

  useEffect(() => {
    if (counted.current.catalogue === catalogue) return;
    counted.current = { catalogue, keys: new Set() };
    setUsage({});
    // Reload goes back to how the tree starts (022).
    setToggled(NOTHING_TOGGLED());
  }, [catalogue]);

  const filtering = words(filterText).length > 0;

  const groups = useMemo(() => {
    if (catalogue.status !== 'loaded') return [];
    const { functions } = catalogue;
    return groupFunctions(functions, filterFunctions(functions, filterText));
  }, [catalogue, filterText]);

  // What's toggled from how groups start, for the filter as it is.
  const toggledNow = filtering
    ? toggled.filtered.text === filterText
      ? toggled.filtered.keys
      : new Set<string>()
    : toggled.unfiltered;

  const isExpanded = (key: string, startsExpanded: boolean) =>
    startsExpanded !== toggledNow.has(key);

  const toggle = (key: string) => {
    const keys = new Set(toggledNow);
    if (!keys.delete(key)) keys.add(key);
    setToggled(t =>
      filtering
        ? { ...t, filtered: { text: filterText, keys } }
        : { ...t, unfiltered: keys },
    );
  };

  // The tree's items as shown, top to bottom.
  const items: Item[] = [];
  const addRows = (matches: FunctionMatch[], level: number, parent: string) =>
    matches.forEach(match =>
      match.fn.signatures.forEach((signature, i) => {
        const key = `${keyOf(match.fn)}\u0000${i}`;
        items.push({ type: 'row', key, level, parent, row: { match, signature, key } });
      }),
    );
  groups.forEach(engine => {
    const engineExpanded = isExpanded(engine.key, true);
    const name = engineName(engine.engine);
    items.push({
      type: 'group',
      key: engine.key,
      level: 1,
      parent: null,
      label: name,
      title: name,
      icon: <DatabaseOutlined />,
      expanded: engineExpanded,
    });
    if (!engineExpanded) return;
    engine.packages.forEach(pkg => {
      const expanded = isExpanded(pkg.key, filtering);
      // Every function in it matched its schema and package alike.
      const [first] = pkg.functions;
      items.push({
        type: 'group',
        key: pkg.key,
        level: 2,
        parent: engine.key,
        label: dotted(pkg.schema, pkg.name),
        title: (
          <span className="package-name">
            {joinedMarks([
              [pkg.schema, first.schema],
              [pkg.name, first.package],
            ])}
          </span>
        ),
        icon: expanded ? <FolderOpenOutlined /> : <FolderOutlined />,
        expanded,
      });
      if (expanded) addRows(pkg.functions, 3, pkg.key);
    });
    addRows(engine.functions, 2, engine.key);
  });

  // The filter or the catalogue changes, so the keyboard starts again
  // from the top.
  useEffect(() => setActiveKey(null), [groups]);

  const activeIndex =
    activeKey === null ? -1 : items.findIndex(item => item.key === activeKey);
  const itemId = (index: number) => `${idPrefix}-${index}`;

  // By its name and each alias, once per catalogue.
  const count = async (fn: SqlFunction) => {
    const forCatalogue = counted.current;
    const key = keyOf(fn);
    if (forCatalogue.keys.has(key)) return;
    forCatalogue.keys.add(key);
    setUsage(u => ({ ...u, [key]: { status: 'loading' } }));
    const names = [fn.name, ...fn.aliases];
    const counts = await Promise.all(names.map(countExamples));
    if (!mounted.current || counted.current !== forCatalogue) return;
    setUsage(u => ({
      ...u,
      [key]: counts.every((c): c is number => c !== null)
        ? {
            status: 'loaded',
            counts: names.map((name, i) => ({ name, files: counts[i] as number })),
          }
        : { status: 'failed' },
    }));
  };

  // Copied, or failed, as file actions do (004).
  const copy = async (row: Row) => {
    try {
      await copyText(Promise.resolve(callText(row.match.fn, row.signature)));
    } catch {
      if (mounted.current) {
        setCopyError("The browser didn't allow copying to the clipboard.");
      }
      return;
    }
    if (!mounted.current) return;
    clearTimeout(copiedTimer.current);
    setCopyError(null);
    setCopied(row.key);
    copiedTimer.current = setTimeout(() => setCopied(null), COPIED_MS);
  };

  // Only the keyboard moves the active item this way.
  const moveTo = (index: number) => {
    setActiveKey(items[index].key);
    setByKeyboard(true);
    document.getElementById(itemId(index))?.scrollIntoView?.({ block: 'nearest' });
  };

  const onFilterKeyDown = (event: React.KeyboardEvent) => {
    if (event.key === 'Escape') {
      event.preventDefault();
      setFilterText('');
    } else if (event.key === 'ArrowDown' && items.length > 0) {
      event.preventDefault();
      list.current?.focus();
      moveTo(0);
    }
  };

  // As the Examples tree's keys (003, 008, 015): Up and Down move, leaving
  // for the filter box past either end; Right expands a group or moves
  // into it, Left collapses one or moves to a row's group. Enter expands
  // or collapses a group, and uses a row's first action, as it opens a
  // file there.
  const onListKeyDown = (event: React.KeyboardEvent) => {
    // Keys on a row's buttons are their own.
    if (event.target !== event.currentTarget) return;
    const item = items[activeIndex] as Item | undefined;
    if (event.key === 'ArrowDown') {
      event.preventDefault();
      if (activeIndex === items.length - 1) filterBox.current?.focus();
      else moveTo(activeIndex + 1);
    } else if (event.key === 'ArrowUp') {
      event.preventDefault();
      if (activeIndex <= 0) filterBox.current?.focus();
      else moveTo(activeIndex - 1);
    } else if (event.key === 'ArrowRight' && item?.type === 'group') {
      event.preventDefault();
      if (!item.expanded) toggle(item.key);
      else if (items[activeIndex + 1]?.parent === item.key) moveTo(activeIndex + 1);
    } else if (event.key === 'ArrowLeft' && item) {
      event.preventDefault();
      if (item.type === 'group' && item.expanded) toggle(item.key);
      else if (item.parent !== null) {
        moveTo(items.findIndex(i => i.key === item.parent));
      }
    } else if (event.key === 'Enter' && item) {
      event.preventDefault();
      if (item.type === 'group') toggle(item.key);
      else copy(item.row);
    }
  };

  // Tabbing in starts at the first item.
  const onListFocus = (event: React.FocusEvent) => {
    if (event.target === event.currentTarget && activeIndex < 0 && items.length) {
      moveTo(0);
    }
  };

  // Clicked, an item is focused and made active, so the keys work from it.
  // Focused first: arriving by focus starts at the first item, which this
  // then overrides.
  const clicked = (key: string) => {
    list.current?.focus({ preventScroll: true });
    setActiveKey(key);
    setByKeyboard(false);
  };

  const indent = (level: number) => ({
    paddingLeft: token.sizeUnit + (level - 1) * TREE_INDENT,
  });

  if (catalogue.status === 'loading') {
    return (
      <div>
        <Spin size="small" /> Loading functions…
      </div>
    );
  }
  if (catalogue.status === 'error') {
    return (
      <components.Alert
        type="error"
        closable={false}
        action={
          <Button size="small" onClick={onRetry}>
            Retry
          </Button>
        }
      >
        {catalogue.message}
      </components.Alert>
    );
  }
  if (catalogue.functions.length === 0) {
    return (
      <Empty
        image={Empty.PRESENTED_IMAGE_SIMPLE}
        description="No functions are set up"
      />
    );
  }
  return (
    <>
      <Input
        ref={filterBox}
        aria-label="Filter functions"
        placeholder="Filter functions"
        prefix={<SearchOutlined />}
        allowClear
        value={filterText}
        onChange={e => setFilterText(e.target.value)}
        onKeyDown={onFilterKeyDown}
        style={{ margin: `${token.marginXS}px 0` }}
      />
      {copyError && (
        <components.Alert type="error" closable onClose={() => setCopyError(null)}>
          Couldn't copy the call: {copyError}
        </components.Alert>
      )}
      {items.length === 0 ? (
        <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="No functions match" />
      ) : (
        <List
          ref={list}
          role="tree"
          aria-label="Functions"
          tabIndex={0}
          aria-activedescendant={activeIndex >= 0 ? itemId(activeIndex) : undefined}
          onKeyDown={onListKeyDown}
          onFocus={onListFocus}
          // Using the mouse, or leaving the tree, closes the keyboard's
          // tooltip.
          onMouseDown={() => setByKeyboard(false)}
          onMouseMove={() => setByKeyboard(false)}
          onBlur={() => setByKeyboard(false)}
        >
          {items.map((item, index) => {
            if (item.type === 'group') {
              return (
                <div
                  key={item.key}
                  id={itemId(index)}
                  role="treeitem"
                  className="function-group"
                  aria-label={item.label}
                  aria-level={item.level}
                  aria-expanded={item.expanded}
                  aria-selected={index === activeIndex}
                  style={indent(item.level)}
                  onClick={() => {
                    clicked(item.key);
                    toggle(item.key);
                  }}
                >
                  <span className="group-icon" aria-hidden>
                    {item.icon}
                  </span>
                  <RowContents
                    name={item.title}
                    tables={[]}
                    tablesKey={item.key}
                    tooltip={null}
                  />
                </div>
              );
            }
            const { row } = item;
            const { fn } = row.match;
            const name = nameInTree(row.match);
            const plainName = fn.package !== null ? fn.name : dotted(fn.schema, fn.name);
            return (
              <div
                key={row.key}
                id={itemId(index)}
                role="treeitem"
                aria-label={signatureText(plainName, row.signature)}
                aria-level={item.level}
                aria-selected={index === activeIndex}
                style={indent(item.level)}
                onClick={() => clicked(row.key)}
                onDoubleClick={() => copy(row)}
              >
                <RowContents
                  name={
                    <Call fn={fn} signature={row.signature} name={name} notes={false} />
                  }
                  tables={[]}
                  tablesKey={row.key}
                  actions={
                    <RowActions
                      row={row}
                      copied={copied === row.key}
                      usage={usage[keyOf(fn)]}
                      onCopy={() => copy(row)}
                      onCount={() => count(fn)}
                      onFind={onSearchFunction}
                    />
                  }
                  keepRoomForActions={false}
                  tooltip={<RowExplanation row={row} />}
                  keyboardActive={byKeyboard && index === activeIndex}
                />
              </div>
            );
          })}
        </List>
      )}
    </>
  );
};
