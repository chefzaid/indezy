import { dashedWords } from './dashed-words';

describe('dashedWords', () => {
  it('joins the words in lower case without accents', () => {
    expect(dashedWords('Développeur Kafka à Lyon')).toBe('developpeur-kafka-a-lyon');
  });

  it('leaves no dash at either end nor two in a row', () => {
    expect(dashedWords('  --Back--end & Kafka!! ')).toBe('back-end-kafka');
  });

  it('reads nothing from a name without a letter or a digit', () => {
    expect(dashedWords('— !? —')).toBe('');
  });

  it('keeps a long run of separators quick', () => {
    expect(dashedWords('a' + '-'.repeat(50_000) + 'b')).toBe('a-b');
  });
});
