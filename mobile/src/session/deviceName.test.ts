import * as Device from 'expo-device';

import { deviceName } from './deviceName';

jest.mock('expo-device', () => ({ modelName: null, deviceName: 'iPhone de Persona Inventada' }));

const mockDevice = Device as { modelName: string | null };

describe('deviceName', () => {
  it.each([
    ['iPhone 15', 'iPhone 15'],
    [null, 'iPhone'],
    ['  ', 'iPhone'],
    [' iPhone\u0000 15\n', 'iPhone 15'],
    ['x'.repeat(80), 'x'.repeat(60)],
  ])('sends the model %p as %p', (model, expected) => {
    mockDevice.modelName = model;

    expect(deviceName()).toBe(expected);
  });
});
