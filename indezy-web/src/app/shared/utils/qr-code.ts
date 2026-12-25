/**
 * Minimal, zero-dependency ISO/IEC 18004 QR Code encoder (Byte mode, Error Correction Level L, Versions 1–10)
 * producing an inline SVG path so sensitive URIs (such as TOTP {@code otpauth://}) never leave the browser.
 */
export interface QrCodeSvg {
  /** Total SVG width/height in modules including the 4-module quiet zone on each side. */
  size: number;
  /** Combined SVG path (`M x y h1v1h-1z`) for all dark modules. */
  path: string;
}

interface VersionSpec {
  version: number;
  totalCodewords: number;
  ecPerBlock: number;
  blocks: number;
  alignment: readonly number[];
}

// ISO/IEC 18004 Table 9 (ECC Level L, Versions 1–10) — covers up to 271 UTF-8 bytes.
const VERSIONS: readonly VersionSpec[] = [
  { version: 1, totalCodewords: 26, ecPerBlock: 7, blocks: 1, alignment: [] },
  { version: 2, totalCodewords: 44, ecPerBlock: 10, blocks: 1, alignment: [6, 18] },
  { version: 3, totalCodewords: 70, ecPerBlock: 15, blocks: 1, alignment: [6, 22] },
  { version: 4, totalCodewords: 100, ecPerBlock: 20, blocks: 1, alignment: [6, 26] },
  { version: 5, totalCodewords: 134, ecPerBlock: 26, blocks: 1, alignment: [6, 30] },
  { version: 6, totalCodewords: 172, ecPerBlock: 18, blocks: 2, alignment: [6, 34] },
  { version: 7, totalCodewords: 196, ecPerBlock: 20, blocks: 2, alignment: [6, 22, 38] },
  { version: 8, totalCodewords: 242, ecPerBlock: 24, blocks: 2, alignment: [6, 24, 42] },
  { version: 9, totalCodewords: 292, ecPerBlock: 30, blocks: 2, alignment: [6, 26, 46] },
  { version: 10, totalCodewords: 346, ecPerBlock: 18, blocks: 4, alignment: [6, 28, 50] }
];

// Version information (18 bits) for versions 7–10 (ISO/IEC 18004 Annex D).
const VERSION_BITS: Readonly<Record<number, number>> = {
  7: 0x07c94,
  8: 0x085bc,
  9: 0x09a99,
  10: 0x0a4d3
};

// Precomputed format information (15 bits, masked with 0x5412) for ECC Level L (01) and masks 0–7.
const FORMAT_BITS_L: readonly number[] = [
  0x77c4, 0x72f3, 0x7daa, 0x789d, 0x662f, 0x6318, 0x6c41, 0x6976
];

const GF_EXP = new Uint8Array(512);
const GF_LOG = new Uint8Array(256);
((): void => {
  let x = 1;
  for (let i = 0; i < 255; i++) {
    GF_EXP[i] = x;
    GF_LOG[x] = i;
    x <<= 1;
    if (x & 0x100) {
      x ^= 0x11d;
    }
  }
  for (let i = 255; i < 512; i++) {
    GF_EXP[i] = GF_EXP[i - 255];
  }
})();

function gfMul(a: number, b: number): number {
  return a === 0 || b === 0 ? 0 : GF_EXP[GF_LOG[a] + GF_LOG[b]];
}

function rsGenerator(degree: number): Uint8Array {
  let poly = new Uint8Array([1]);
  for (let i = 0; i < degree; i++) {
    const next = new Uint8Array(poly.length + 1);
    const factor = GF_EXP[i];
    for (let j = 0; j < poly.length; j++) {
      next[j] ^= poly[j];
      next[j + 1] ^= gfMul(poly[j], factor);
    }
    poly = next;
  }
  return poly;
}

function rsRemainder(data: Uint8Array, ecCount: number): Uint8Array {
  const gen = rsGenerator(ecCount);
  const rem = new Uint8Array(ecCount);
  for (const byte of data) {
    const factor = byte ^ rem[0];
    rem.copyWithin(0, 1);
    rem[ecCount - 1] = 0;
    for (let i = 0; i < ecCount; i++) {
      rem[i] ^= gfMul(gen[i + 1], factor);
    }
  }
  return rem;
}

function selectVersion(byteLength: number): VersionSpec {
  for (const spec of VERSIONS) {
    const dataCodewords = spec.totalCodewords - spec.ecPerBlock * spec.blocks;
    const countBits = spec.version <= 9 ? 8 : 16;
    const capacityBits = dataCodewords * 8;
    if (4 + countBits + byteLength * 8 <= capacityBits) {
      return spec;
    }
  }
  throw new Error('QR payload too long');
}

function encodeCodewords(bytes: Uint8Array, spec: VersionSpec): Uint8Array {
  const dataCodewords = spec.totalCodewords - spec.ecPerBlock * spec.blocks;
  const bits: number[] = [];
  const pushBits = (value: number, length: number): void => {
    for (let i = length - 1; i >= 0; i--) {
      bits.push((value >>> i) & 1);
    }
  };
  // Byte mode indicator (0100) + character count + payload.
  pushBits(0b0100, 4);
  pushBits(bytes.length, spec.version <= 9 ? 8 : 16);
  for (const byte of bytes) {
    pushBits(byte, 8);
  }
  const capacityBits = dataCodewords * 8;
  pushBits(0, Math.min(4, capacityBits - bits.length));
  while (bits.length % 8 !== 0) {
    bits.push(0);
  }
  const data = new Uint8Array(dataCodewords);
  for (let i = 0; i < bits.length / 8; i++) {
    let b = 0;
    for (let j = 0; j < 8; j++) {
      b = (b << 1) | bits[i * 8 + j];
    }
    data[i] = b;
  }
  const padBytes = [0xec, 0x11];
  for (let i = bits.length / 8, p = 0; i < dataCodewords; i++, p = (p + 1) & 1) {
    data[i] = padBytes[p];
  }

  // Split into RS blocks (group 1 shorter blocks, group 2 longer blocks).
  const shortLen = Math.floor(dataCodewords / spec.blocks);
  const longCount = dataCodewords % spec.blocks;
  const shortCount = spec.blocks - longCount;
  const dataBlocks: Uint8Array[] = [];
  const ecBlocks: Uint8Array[] = [];
  let offset = 0;
  for (let b = 0; b < spec.blocks; b++) {
    const len = shortLen + (b >= shortCount ? 1 : 0);
    const block = data.slice(offset, offset + len);
    offset += len;
    dataBlocks.push(block);
    ecBlocks.push(rsRemainder(block, spec.ecPerBlock));
  }

  const out = new Uint8Array(spec.totalCodewords);
  let idx = 0;
  const maxDataLen = shortLen + (longCount > 0 ? 1 : 0);
  for (let i = 0; i < maxDataLen; i++) {
    for (const block of dataBlocks) {
      if (i < block.length) {
        out[idx++] = block[i];
      }
    }
  }
  for (let i = 0; i < spec.ecPerBlock; i++) {
    for (const ec of ecBlocks) {
      out[idx++] = ec[i];
    }
  }
  return out;
}

function createMatrix(spec: VersionSpec, codewords: Uint8Array): boolean[][] {
  const n = spec.version * 4 + 17;
  const modules: boolean[][] = Array.from({ length: n }, () => Array<boolean>(n).fill(false));
  const reserved: boolean[][] = Array.from({ length: n }, () => Array<boolean>(n).fill(false));

  const setFunction = (r: number, c: number, dark: boolean): void => {
    if (r >= 0 && r < n && c >= 0 && c < n) {
      modules[r][c] = dark;
      reserved[r][c] = true;
    }
  };

  const drawFinder = (top: number, left: number): void => {
    for (let dr = -1; dr <= 7; dr++) {
      for (let dc = -1; dc <= 7; dc++) {
        const inside = dr >= 0 && dr <= 6 && dc >= 0 && dc <= 6;
        const dark = inside && (dr === 0 || dr === 6 || dc === 0 || dc === 6 || (dr >= 2 && dr <= 4 && dc >= 2 && dc <= 4));
        setFunction(top + dr, left + dc, dark);
      }
    }
  };

  drawFinder(0, 0);
  drawFinder(0, n - 7);
  drawFinder(n - 7, 0);

  // Timing patterns.
  for (let i = 8; i < n - 8; i++) {
    setFunction(6, i, i % 2 === 0);
    setFunction(i, 6, i % 2 === 0);
  }

  // Alignment patterns.
  for (const r of spec.alignment) {
    for (const c of spec.alignment) {
      if (reserved[r][c]) {
        continue;
      }
      for (let dr = -2; dr <= 2; dr++) {
        for (let dc = -2; dc <= 2; dc++) {
          const dark = Math.max(Math.abs(dr), Math.abs(dc)) !== 1;
          setFunction(r + dr, c + dc, dark);
        }
      }
    }
  }

  // Reserve format info areas and dark module.
  for (let i = 0; i <= 8; i++) {
    if (i !== 6) {
      reserved[8][i] = true;
      reserved[i][8] = true;
    }
  }
  for (let i = n - 8; i < n; i++) {
    reserved[8][i] = true;
    reserved[i][8] = true;
  }
  setFunction(n - 8, 8, true);

  // Version info areas for version >= 7.
  const versionBits = VERSION_BITS[spec.version];
  if (versionBits !== undefined) {
    for (let i = 0; i < 18; i++) {
      const bit = ((versionBits >>> i) & 1) === 1;
      const r = Math.floor(i / 3);
      const c = n - 11 + (i % 3);
      setFunction(r, c, bit);
      setFunction(c, r, bit);
    }
  }

  // Place data bits in 2-column upward/downward zig-zag.
  let bitIdx = 0;
  const totalBits = codewords.length * 8;
  let right = n - 1;
  while (right >= 1) {
    if (right === 6) {
      right = 5;
    }
    const upward = ((n - 1 - right) % 4) === 0;
    for (let step = 0; step < n; step++) {
      const r = upward ? n - 1 - step : step;
      for (let dx = 0; dx < 2; dx++) {
        const c = right - dx;
        if (!reserved[r][c]) {
          let dark = false;
          if (bitIdx < totalBits) {
            dark = ((codewords[bitIdx >>> 3] >>> (7 - (bitIdx & 7))) & 1) === 1;
            bitIdx++;
          }
          modules[r][c] = dark;
        }
      }
    }
    right -= 2;
  }

  // Apply mask 0 (r + c) % 2 === 0 and write format info for ECC Level L, mask 0.
  const mask = 0;
  for (let r = 0; r < n; r++) {
    for (let c = 0; c < n; c++) {
      if (!reserved[r][c] && ((r + c) % 2 === 0)) {
        modules[r][c] = !modules[r][c];
      }
    }
  }

  const fmt = FORMAT_BITS_L[mask];
  for (let i = 0; i <= 5; i++) {
    modules[8][i] = ((fmt >>> (14 - i)) & 1) === 1;
  }
  modules[8][7] = ((fmt >>> 8) & 1) === 1;
  modules[8][8] = ((fmt >>> 7) & 1) === 1;
  modules[7][8] = ((fmt >>> 6) & 1) === 1;
  for (let i = 0; i <= 5; i++) {
    modules[5 - i][8] = ((fmt >>> (5 - i)) & 1) === 1;
  }
  for (let i = 0; i <= 6; i++) {
    modules[n - 1 - i][8] = ((fmt >>> (14 - i)) & 1) === 1;
  }
  for (let i = 0; i <= 7; i++) {
    modules[8][n - 8 + i] = ((fmt >>> (7 - i)) & 1) === 1;
  }
  return modules;
}

/** Encodes {@code text} as a scannable QR code SVG path with a 4-module quiet zone. */
export function buildQrCodeSvg(text: string): QrCodeSvg | null {
  if (!text) {
    return null;
  }
  try {
    const bytes = new TextEncoder().encode(text);
    const spec = selectVersion(bytes.length);
    const codewords = encodeCodewords(bytes, spec);
    const matrix = createMatrix(spec, codewords);
    const quiet = 4;
    const parts: string[] = [];
    for (let r = 0; r < matrix.length; r++) {
      for (let c = 0; c < matrix.length; c++) {
        if (matrix[r][c]) {
          parts.push(`M${c + quiet},${r + quiet}h1v1h-1z`);
        }
      }
    }
    return { size: matrix.length + quiet * 2, path: parts.join('') };
  } catch {
    return null;
  }
}
