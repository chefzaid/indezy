/** A name's words in lower case without accents, joined by dashes: "Développeur Kafka !" reads "developpeur-kafka". */
export function dashedWords(text: string): string {
  return text.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase().split(/[^a-z0-9]+/).filter(Boolean).join('-');
}
