// Marking what a search or filter matched in some text (006, 019).
import React from 'react';
import type { Match } from './api';

/** The code points of `chars` from `from` until `to`, with `matches` marked. */
export function highlighted(
  chars: string[],
  from: number,
  to: number,
  matches: Match[],
): React.ReactNode[] {
  const parts: React.ReactNode[] = [];
  let at = from;
  matches.forEach(match => {
    const start = Math.max(match.start, from);
    const end = Math.min(match.end, to);
    if (start >= end) return;
    if (start > at) parts.push(chars.slice(at, start).join(''));
    parts.push(<mark key={start}>{chars.slice(start, end).join('')}</mark>);
    at = end;
  });
  if (at < to) parts.push(chars.slice(at, to).join(''));
  return parts;
}
