import { externalUrl } from './external-url';

describe('externalUrl', () => {
  it('keeps valid http and https links and prepends https:// for bare domains', () => {
    expect(externalUrl('https://swirlit.dev/jobs')).toBe('https://swirlit.dev/jobs');
    expect(externalUrl('http://example.com')).toBe('http://example.com');
    expect(externalUrl('linkedin.com/in/alice')).toBe('https://linkedin.com/in/alice');
    expect(externalUrl('  www.malt.fr/profile  ')).toBe('https://www.malt.fr/profile');
  });

  it('rejects blank strings and unsafe schemes', () => {
    expect(externalUrl('')).toBeNull();
    expect(externalUrl('   ')).toBeNull();
    expect(externalUrl(null)).toBeNull();
    expect(externalUrl('javascript:alert(1)')).toBeNull();
    expect(externalUrl('JAVASCRIPT:void(0)')).toBeNull();
    expect(externalUrl('data:text/html,<script>alert(1)</script>')).toBeNull();
    expect(externalUrl('vbscript:msgbox(1)')).toBeNull();
    expect(externalUrl('file:///etc/passwd')).toBeNull();
    expect(externalUrl('/relative/path')).toBeNull();
    expect(externalUrl('//evil.example/phish')).toBeNull();
    expect(externalUrl('http://[invalid')).toBeNull();
  });
});
