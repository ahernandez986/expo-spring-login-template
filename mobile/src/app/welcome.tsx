import { useRouter } from 'expo-router';

import { getBaseUrl } from '../api/baseUrl';
import { useSession } from '../session/SessionProvider';
import { WelcomeScreen } from '../welcome/WelcomeScreen';

export default function Welcome() {
  const router = useRouter();
  const session = useSession();
  const baseUrl = getBaseUrl();
  return baseUrl && session ? (
    <WelcomeScreen baseUrl={baseUrl} onOpenNotice={() => router.push('/privacy-notice')} session={session} />
  ) : null;
}
