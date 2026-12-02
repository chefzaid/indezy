import { roundHalfUp } from './money';

describe('roundHalfUp', () => {
  it('rounds halves away from zero, as the server does, whatever the binary noise of a product', () => {
    expect(Math.round(0.5 * 16.65 * 100)).toBe(832);
    expect(roundHalfUp(0.5 * 16.65 * 100)).toBe(833);
    expect(roundHalfUp(1.005 * 100)).toBe(101);
    expect(roundHalfUp(-32512.5)).toBe(-32513);
    expect(roundHalfUp(2.4)).toBe(2);
    expect(roundHalfUp(-2.4)).toBe(-2);
    expect(roundHalfUp(0)).toBe(0);
    expect(Object.is(roundHalfUp(-0.2), 0)).toBeTrue();
  });
});
