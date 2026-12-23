import { GoogleSans_500Medium } from '@expo-google-fonts/google-sans/500Medium';
import { Manrope_400Regular } from '@expo-google-fonts/manrope/400Regular';
import { Manrope_600SemiBold } from '@expo-google-fonts/manrope/600SemiBold';
import { Manrope_700Bold } from '@expo-google-fonts/manrope/700Bold';
import type { FontFamilyDefinition } from 'expo-font';

import { fontFamily, googleFontFamily } from './tokens';

/**
 * One family with its weights, so `fontWeight` picks the face. If the fonts do not load, iOS falls
 * back to the system font and keeps the weight.
 */
export const fonts: FontFamilyDefinition[] = [
  {
    fontFamily,
    fontDefinitions: [
      { path: Manrope_400Regular, weight: 400, style: 'normal' },
      { path: Manrope_600SemiBold, weight: 600, style: 'normal' },
      { path: Manrope_700Bold, weight: 700, style: 'normal' },
    ],
  },
  {
    fontFamily: googleFontFamily,
    fontDefinitions: [{ path: GoogleSans_500Medium, weight: 500, style: 'normal' }],
  },
];
