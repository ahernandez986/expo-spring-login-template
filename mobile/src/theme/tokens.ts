import type { TextStyle } from 'react-native';

/** Change the colors here. `theme.test.ts` checks their contrast. */
export const colors = {
  background: '#F7F6F3',
  surface: '#FFFFFF',
  text: '#1D2524',
  textMuted: '#5B6664',
  primary: '#2E6B63',
  /** Pressed state of `primary`, and text over `primarySoft`. */
  primaryStrong: '#1F4F49',
  primarySoft: '#E6EFEC',
  onPrimary: '#FFFFFF',
  neutralSoft: '#EDEFEC',
  /** Edges of cards and secondary buttons, which are also recognizable without them. */
  border: '#E7E9E6',
  buttonBorder: '#D9DEDC',
  /** Darker than the others, because an empty field is only recognizable by its edge. */
  inputBorder: '#7A8784',
  /** For alerts and destructive actions only, always with text or an icon. */
  danger: '#A63A32',
  /** Pressed state of a `danger` button. */
  dangerStrong: '#7F2B25',
  /** For alerts only, always with text or an icon. */
  warning: '#6E4709',
  warningSoft: '#FBF0DC',
  /** Dark theme of the Google button. Its brand rules fix these values: use them nowhere else. */
  googleFill: '#131314',
  googlePressed: '#2A2A2C',
  googleStroke: '#8E918F',
  googleText: '#E3E3E3',
} as const;

export const spacing = { tiny: 4, small: 8, compact: 12, medium: 16, large: 20, extraLarge: 28 } as const;

export const radius = { badge: 8, control: 10, button: 12, banner: 14, card: 16 } as const;

/** Apple asks for 44 points. Smaller controls extend their area with `hitSlop`. */
export const minTouchTarget = 44;

export const buttonHeight = 54;

/** Sides of the square or circle behind an icon. */
export const iconBox = { small: 28, medium: 36, back: 46, large: 56 } as const;

export const fontFamily = 'Manrope';

/** Only for the Google button, as its brand rules ask. */
export const googleFontFamily = 'Google Sans';

const text = (
  fontSize: number,
  lineHeight: number,
  fontWeight: '400' | '600' | '700',
  letterSpacing = 0,
) => ({ fontFamily, fontSize, lineHeight, fontWeight, letterSpacing }) satisfies TextStyle;

export const typography = {
  amount: text(40, 48, '700', -0.7),
  hero: text(34, 42, '700', -0.7),
  title: text(26, 34, '700', -0.3),
  subtitle: text(20, 28, '700', -0.2),
  lead: text(17, 26, '400'),
  button: text(16, 22, '600'),
  heading: text(15, 21, '700'),
  bodyStrong: text(15, 21, '600'),
  body: text(15, 21, '400'),
  description: text(14, 20, '400'),
  label: text(14, 20, '600'),
  small: text(13, 19, '400'),
  caption: text(12, 17, '400'),
  tab: text(12, 17, '600'),
  google: { ...text(16, 22, '400'), fontFamily: googleFontFamily, fontWeight: '500' },
} as const;
