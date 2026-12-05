import * as path from 'path';

const shellQuote = (value: string): string => `'${value.replace(/'/g, `'"'"'`)}'`;

/** Monitor the existing desktop instance before launching a replacement. */
export function buildFocusGuardianScript(execPath: string): string {
  // pgrep matches Linux's comm field (limited to 15 characters), not a shell
  // command line which might itself contain the executable's name.
  const processName = path.basename(execPath).slice(0, 15)
    .replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return [
    '#!/bin/sh',
    'while :; do',
    `  if ! pgrep -u "$(id -u)" -x ${shellQuote(processName)} >/dev/null; then`,
    `    ${shellQuote(execPath)} &`,
    '    wait "$!"',
    '  fi',
    '  sleep 2',
    'done',
    '',
  ].join('\n');
}

export function quoteSystemdArgument(value: string): string {
  return `"${value.replace(/\\/g, '\\\\').replace(/"/g, '\\"').replace(/%/g, '%%').replace(/\$/g, '$$')}"`;
}
