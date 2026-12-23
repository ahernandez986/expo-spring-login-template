import { waitingTime } from './failures';

describe('waitingTime', () => {
  it.each([
    [null, 'unos minutos'],
    [1, '1 minuto'],
    [61, '2 minutos'],
    [3540, '59 minutos'],
    [3541, '1 hora'],
    [3601, '2 horas'],
    [86_400, '24 horas'],
  ])('rounds %p seconds up to %p', (seconds, text) => {
    expect(waitingTime(seconds)).toBe(text);
  });
});
