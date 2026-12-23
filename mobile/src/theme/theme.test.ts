import { fonts } from './fonts';
import { colors, typography } from './tokens';

function luminance(hex: string): number {
  const [red, green, blue] = [1, 3, 5].map((start) => {
    const channel = parseInt(hex.slice(start, start + 2), 16) / 255;
    return channel <= 0.04045 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4;
  }) as [number, number, number];
  return 0.2126 * red + 0.7152 * green + 0.0722 * blue;
}

/** Contrast ratio of WCAG 2.2. */
function contrast(first: string, second: string): number {
  const [light, dark] = [luminance(first), luminance(second)].sort((a, b) => b - a) as [number, number];
  return (light + 0.05) / (dark + 0.05);
}

type Color = keyof typeof colors;

describe('theme', () => {
  it('measures contrast like WCAG', () => {
    expect(contrast('#000000', '#FFFFFF')).toBeCloseTo(21);
    expect(contrast('#777777', '#FFFFFF')).toBeCloseTo(4.48, 2);
  });

  it.each<[Color, Color]>([
    ['text', 'background'],
    ['text', 'surface'],
    ['text', 'neutralSoft'],
    ['textMuted', 'background'],
    ['textMuted', 'surface'],
    ['textMuted', 'neutralSoft'],
    ['primary', 'background'],
    ['primary', 'surface'],
    ['primary', 'primarySoft'],
    ['primaryStrong', 'primarySoft'],
    ['onPrimary', 'primary'],
    ['onPrimary', 'primaryStrong'],
    ['onPrimary', 'danger'],
    ['onPrimary', 'dangerStrong'],
    ['onPrimary', 'text'],
    ['danger', 'background'],
    ['danger', 'surface'],
    ['danger', 'neutralSoft'],
    ['warning', 'warningSoft'],
    ['googleText', 'googleFill'],
    ['googleText', 'googlePressed'],
  ])('keeps %s readable over %s', (foreground, background) => {
    expect(contrast(colors[foreground], colors[background])).toBeGreaterThanOrEqual(4.5);
  });

  it.each<Color>(['background', 'surface'])('keeps the edge of a field visible over %s', (background) => {
    expect(contrast(colors.inputBorder, colors[background])).toBeGreaterThanOrEqual(3);
  });

  it('loads every weight that the text styles use', () => {
    const loaded = fonts.flatMap(({ fontFamily, fontDefinitions }) =>
      fontDefinitions.map(({ weight }) => `${fontFamily} ${weight}`),
    );
    const used = Object.values(typography).map((style) => `${style.fontFamily} ${style.fontWeight}`);

    expect([...new Set(used)].sort()).toEqual(loaded.sort());
  });
});
