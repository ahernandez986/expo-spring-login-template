import { useWindowDimensions } from 'react-native';

/** With the largest letters, two texts no longer fit side by side. */
export const useLargeText = (): boolean => useWindowDimensions().fontScale >= 1.5;
