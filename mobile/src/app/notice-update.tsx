import { useRouter } from 'expo-router';

import { NoticeUpdateScreen } from '../privacy/NoticeUpdateScreen';
import { useSession } from '../session/SessionProvider';

export default function NoticeUpdate() {
  const router = useRouter();
  const session = useSession();
  return session ? (
    <NoticeUpdateScreen
      onDeleteAccount={() => router.push('/delete-account')}
      onOpenNotice={() => router.push('/privacy-notice')}
      session={session}
    />
  ) : null;
}
