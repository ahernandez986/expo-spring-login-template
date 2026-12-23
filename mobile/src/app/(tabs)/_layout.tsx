import { Tabs } from 'expo-router/js-tabs';
import House from 'lucide-react-native/icons/house';
import Settings from 'lucide-react-native/icons/settings';
import { useWindowDimensions } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { colors, typography } from '../../theme/tokens';

/** Room for the icon, without the label. */
const ICON_AREA = 43;

export default function TabsLayout() {
  const { bottom } = useSafeAreaInsets();
  const { fontScale } = useWindowDimensions();
  // The bar has a fixed height, so it must grow with the size of letter that the person chose.
  const height = ICON_AREA + typography.tab.lineHeight * fontScale + bottom;

  return (
    <Tabs
      screenOptions={{
        headerShown: false,
        sceneStyle: { backgroundColor: colors.background },
        tabBarActiveTintColor: colors.primary,
        // On iOS the labels keep their size unless it says so.
        tabBarAllowFontScaling: true,
        tabBarInactiveTintColor: colors.textMuted,
        tabBarLabelStyle: typography.tab,
        tabBarStyle: { backgroundColor: colors.surface, borderTopColor: colors.border, height },
      }}
    >
      <Tabs.Screen
        name="index"
        options={{
          title: 'Inicio',
          tabBarAccessibilityLabel: 'Inicio, pestaña 1 de 2',
          tabBarIcon: ({ color }) => <House color={color} size={22} strokeWidth={2} />,
        }}
      />
      <Tabs.Screen
        name="settings"
        options={{
          title: 'Ajustes',
          tabBarAccessibilityLabel: 'Ajustes, pestaña 2 de 2',
          tabBarIcon: ({ color }) => <Settings color={color} size={22} strokeWidth={2} />,
        }}
      />
    </Tabs>
  );
}
