import { readFileSync, readdirSync } from 'fs';
import { join } from 'path';

import app from '../app.json';
import { identity } from './identity';

const sources = readdirSync(__dirname, { recursive: true, encoding: 'utf8' })
  .filter((file) => /\.tsx?$/.test(file) && !/\.test\.tsx?$/.test(file) && !file.startsWith(join('api', 'generated')))
  .map((file) => ({ file, text: readFileSync(join(__dirname, file), 'utf8') }));

describe('identity', () => {
  it('has the name of app.json', () => {
    expect(identity.name).toBe(app.expo.name);
  });

  /** Only as a whole text, because a short name could be part of the code or of a longer sentence. */
  it.each([identity.name, identity.summary])('is the only file that says %s', (text) => {
    const written = new RegExp(`[>'"\`] ?${text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')} ?[<'"\`{·]`);
    const files = sources.filter((source) => written.test(source.text.replace(/\s+/g, ' ')));

    expect(files.map(({ file }) => file)).toEqual(['identity.ts']);
  });
});
