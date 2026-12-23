import { PrivacyNoticeScreen } from '../privacy/PrivacyNoticeScreen';
import { useGoBack } from '../ui/useGoBack';

export default function PrivacyNotice() {
  return <PrivacyNoticeScreen onBack={useGoBack()} />;
}
