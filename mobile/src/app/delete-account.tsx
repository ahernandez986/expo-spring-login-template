import { DeleteAccountScreen } from '../account/DeleteAccountScreen';
import { getBaseUrl } from '../api/baseUrl';
import { useSession } from '../session/SessionProvider';
import { useGoBack } from '../ui/useGoBack';

export default function DeleteAccount() {
  const goBack = useGoBack();
  const session = useSession();
  const baseUrl = getBaseUrl();
  return baseUrl && session ? <DeleteAccountScreen baseUrl={baseUrl} onBack={goBack} session={session} /> : null;
}
