import { useRouter } from 'expo-router';

import { SettingsScreen } from '../../settings/SettingsScreen';

export default function Settings() {
  const router = useRouter();
  return (
    <SettingsScreen
      onOpenNotice={() => router.push('/privacy-notice')}
      onOpenSecurity={() => router.push('/security')}
    />
  );
}
