import * as Device from 'expo-device';

const MAX_LENGTH = 60;

/** The model, such as iPhone 15. Never the name that its owner gave it, which often includes theirs. */
export function deviceName(): string {
  const model = (Device.modelName ?? '').replace(/[\u0000-\u001F\u007F]/g, '').trim();
  return model.slice(0, MAX_LENGTH).trim() || 'iPhone';
}
