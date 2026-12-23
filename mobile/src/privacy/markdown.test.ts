import { readFileSync } from 'node:fs';
import { join } from 'node:path';

import { parseMarkdown } from './markdown';

const NOTICE = readFileSync(join(__dirname, '../../../docs/aviso-de-privacidad.md'), 'utf8');

describe('parseMarkdown', () => {
  it('reads titles, lists and bold text', () => {
    expect(parseMarkdown('# Aviso\n\nVersión 1\n\n## Datos\n\n- **Nombre:** el tuyo.\r\n- Correo')).toEqual([
      { kind: 'title', text: 'Aviso' },
      { kind: 'paragraph', spans: [{ text: 'Versión 1', bold: false }] },
      { kind: 'heading', text: 'Datos' },
      {
        kind: 'item',
        spans: [
          { text: 'Nombre:', bold: true },
          { text: ' el tuyo.', bold: false },
        ],
      },
      { kind: 'item', spans: [{ text: 'Correo', bold: false }] },
    ]);
  });

  it('understands everything that the real notice uses, without losing words', () => {
    const blocks = parseMarkdown(NOTICE);
    const texts = blocks.map((block) => ('text' in block ? block.text : block.spans.map(({ text }) => text).join('')));

    expect(blocks.filter(({ kind }) => kind === 'title')).toHaveLength(1);
    expect(blocks.filter(({ kind }) => kind === 'heading').length).toBeGreaterThan(5);
    texts.forEach((text) => expect(text).not.toMatch(/[*#`[\]|]|^\d+\.|^[-+>]/));
    expect(texts.join(' ').split(/\s+/)).toHaveLength(
      NOTICE.replace(/^(#+|-) /gm, '').replaceAll('**', '').trim().split(/\s+/).length,
    );
  });
});
