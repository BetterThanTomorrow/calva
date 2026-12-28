/**
 * Output destination types and pure utility functions.
 * This module is free of VS Code dependencies so it can be unit-tested directly.
 */

import * as path from 'path';
import ansiRegex = require('ansi-regex');

export type OutputDestination =
  | 'repl-window'
  | 'output-channel'
  | 'terminal'
  | 'output-view'
  | 'output-sidebar';

export function isWebviewOutputDestination(destination: string): boolean {
  return destination === 'output-view' || destination === 'output-sidebar';
}

/**
 * Only the terminal renders ANSI escape codes. Everywhere else they would show up as raw text,
 * e.g. `^[[31m` in matcher-combinators' output of a failed test.
 */
export function destinationSupportsAnsi(destination: string): boolean {
  return destination === 'terminal';
}

/**
 * A destination value as it appears in user configuration.
 * - A bare string: single destination (builtin name or file path)
 * - A top-level array: multiple destinations
 * - A nested string[] element inside the array: path segments joined via path.join
 */
export type OutputDestinationValue = string | (string | string[])[];

/** Returns the message as the destination gets it, without ANSI escape codes unless it renders them. */
export function messageForDestination(destination: string, message: string): string {
  return destinationSupportsAnsi(destination) ? message : message.replace(ansiRegex(), '');
}

export function normalizeDestinations(value: OutputDestinationValue): string[] {
  if (!Array.isArray(value)) {
    return [value];
  }
  const result: string[] = [];
  for (const element of value) {
    if (Array.isArray(element)) {
      result.push(path.join(...element));
    } else {
      result.push(element);
    }
  }
  return [...new Set(result)];
}
