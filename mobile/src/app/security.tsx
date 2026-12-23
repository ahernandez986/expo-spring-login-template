import { useRouter } from 'expo-router';

import { SecurityScreen } from '../security/SecurityScreen';
import { useSession } from '../session/SessionProvider';
import { useGoBack } from '../ui/useGoBack';

export default function Security() {
  const router = useRouter();
  const goBack = useGoBack();
  const session = useSession();
  return session ? (
    <SecurityScreen onBack={goBack} onDeleteAccount={() => router.push('/delete-account')} session={session} />
  ) : null;
}
