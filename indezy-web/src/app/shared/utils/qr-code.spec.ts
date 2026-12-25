import { buildQrCodeSvg } from './qr-code';

describe('buildQrCodeSvg', () => {
  it('returns null for empty text and builds a valid SVG path for otpauth URIs', () => {
    expect(buildQrCodeSvg('')).toBeNull();
    const qr = buildQrCodeSvg('otpauth://totp/Indezy:ada%40example.com?secret=JBSWY3DPEHPK3PXP&issuer=Indezy');
    expect(qr).not.toBeNull();
    expect(qr!.size).toBeGreaterThanOrEqual(29);
    expect(qr!.path).toContain('M4,4h1v1h-1z');
  });

  it('handles longer version >= 7 payloads and rejects oversized strings safely', () => {
    const longUri = 'otpauth://totp/Indezy:' + 'a'.repeat(160) + '?secret=JBSWY3DPEHPK3PXP';
    const qr = buildQrCodeSvg(longUri);
    expect(qr).not.toBeNull();
    expect(qr!.size).toBeGreaterThanOrEqual(45 + 8);
    // Version 10 payload (> 230 bytes) exercises 16-bit character count and uneven RS blocks
    const v10 = buildQrCodeSvg('a'.repeat(250));
    expect(v10).not.toBeNull();
    expect(v10!.size).toBe(57 + 8);
    expect(buildQrCodeSvg('x'.repeat(400))).toBeNull();
  });
});
