// Functions explained where the Examples tab names them (019): a tooltip
// on a function's suggestion or chip with its signatures and description,
// when the function catalogue has it. Outlines don't record a call's
// package, so a name may be several functions, across engines and
// packages (022): the tooltip has them all.
import React, { useEffect, useState } from 'react';
import { Tooltip } from 'antd';
import type { TooltipProps } from 'antd';
import { theme } from '@apache-superset/core';
import { SqlFunction } from './api';
import { Call, engineName } from './Functions';

// As rows' tooltips (008).
const TOOLTIP_DELAY_S = 0.5;

/** The functions called `name` or with it as an alias, ignoring case, as
 * outlines name functions in upper case (018), in the catalogue's order. */
export const findFunctions = (
  functions: SqlFunction[],
  name: string,
): SqlFunction[] => {
  const lower = name.toLowerCase();
  return functions.filter(fn => fn.name === lower || fn.aliases.includes(lower));
};

// Tooltips have their own colours, so quieter parts fade rather than
// taking the theme's secondary text colour.
const Content = theme.styled.div`
  .call {
    display: block;
    font-family: ${({ theme }) => theme.fontFamilyCode};
    font-size: ${({ theme }) => theme.fontSizeSM}px;
    overflow-wrap: anywhere;
  }
  .call-type,
  .call-note,
  .engine {
    opacity: 0.75;
  }
  .call-note {
    font-family: ${({ theme }) => theme.fontFamily};
    font-style: italic;
  }
  .call + .description {
    margin-top: ${({ theme }) => theme.sizeUnit * 2}px;
  }
  .function + .function {
    margin-top: ${({ theme }) => theme.sizeUnit * 3}px;
  }
`;

/** Each of `fns`: the engine it runs on, its signatures as calls by its
 * full name, and its description. */
const FunctionDetail = ({ fns }: { fns: SqlFunction[] }) => (
  <Content>
    {fns.map((fn, f) => (
      <div key={f} className="function">
        <div className="engine">{engineName(fn.engine)}</div>
        {fn.signatures.map((signature, i) => (
          <Call key={i} fn={fn} signature={signature} />
        ))}
        {fn.description && <div className="description">{fn.description}</div>}
      </div>
    ))}
  </Content>
);

/**
 * `children` with a tooltip explaining `fns`, opened by hovering or
 * focusing it, or after the usual delay when `keyboardActive` (the
 * keyboard made it a list's active row, 008). Just `children` when
 * there are none.
 */
export const FunctionTip = ({
  fns,
  keyboardActive = false,
  placement = 'right',
  children,
}: {
  fns: SqlFunction[];
  keyboardActive?: boolean;
  placement?: TooltipProps['placement'];
  children: React.ReactElement;
}) => {
  const [open, setOpen] = useState(false);
  const [keyboardOpen, setKeyboardOpen] = useState(false);
  useEffect(() => {
    if (!keyboardActive) {
      setKeyboardOpen(false);
      return undefined;
    }
    const timer = setTimeout(() => setKeyboardOpen(true), TOOLTIP_DELAY_S * 1000);
    return () => clearTimeout(timer);
  }, [keyboardActive]);
  if (fns.length === 0) return children;
  return (
    <Tooltip
      title={<FunctionDetail fns={fns} />}
      placement={placement}
      trigger={['hover', 'focus']}
      mouseEnterDelay={TOOLTIP_DELAY_S}
      open={open || keyboardOpen}
      onOpenChange={setOpen}
      destroyOnHidden
    >
      {children}
    </Tooltip>
  );
};
