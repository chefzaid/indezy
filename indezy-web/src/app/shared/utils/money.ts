/**
 * Rounds to the nearest whole number, halves away from zero, as the server's `RoundingMode.HALF_UP` does: the binary
 * noise of a product is dropped first, so half a day at 16.65 (832.4999… cents) gives 833 cents, not 832.
 */
export function roundHalfUp(value: number): number {
  return Math.sign(value) * Math.round(Number(Math.abs(value).toFixed(6))) || 0;
}
