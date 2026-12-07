const MAX_RUN = 0x7f

function equalPixel(data: Uint8Array, left: number, right: number, bytesPerPixel: number): boolean {
  for (let index = 0; index < bytesPerPixel; index += 1) {
    if (data[left + index] !== data[right + index]) return false
  }
  return true
}

/**
 * Globally optimal PackBits-like RLE encoder (docs/protocol/face-previews.md §1.3) in O(N) time.
 * Uses sliding-window monotonic deques over repeat packets (1..127 identical units, cost 1 + bpp)
 * and literal packets (1..127 raw units, cost 1 + count * bpp).
 */
export function encodeRleOptimal(data: Uint8Array, bytesPerPixel: number): Uint8Array {
  if (bytesPerPixel < 1 || data.length % bytesPerPixel !== 0) {
    throw new Error(`RLE input length ${data.length} is not divisible by bpp ${bytesPerPixel}`)
  }
  const count = data.length / bytesPerPixel
  if (count === 0) return new Uint8Array(0)

  const dp = new Int32Array(count + 1)
  const prev = new Int32Array(count + 1)
  const isRepeat = new Uint8Array(count + 1)

  // Sliding-window minimum of (dp[j] - j * bpp) for j in [i - MAX_RUN, i - 1]
  const litQueue = new Int32Array(count + 1)
  const litValues = new Int32Array(count + 1)
  let litHead = 0
  let litTail = 0

  // Sliding-window minimum of dp[j] for j in [max(runStart, i - MAX_RUN), i - 1]
  const repQueue = new Int32Array(count + 1)
  let repHead = 0
  let repTail = 0

  let runStart = 0
  for (let i = 1; i <= count; i += 1) {
    const j = i - 1
    const litValue = dp[j]! - j * bytesPerPixel
    while (litTail > litHead && litValues[litTail - 1]! >= litValue) litTail -= 1
    litQueue[litTail] = j
    litValues[litTail] = litValue
    litTail += 1
    while (litQueue[litHead]! < i - MAX_RUN) litHead += 1

    if (i >= 2 && !equalPixel(data, (i - 1) * bytesPerPixel, (i - 2) * bytesPerPixel, bytesPerPixel)) {
      runStart = i - 1
      repHead = 0
      repTail = 0
    }
    const dpJ = dp[j]!
    while (repTail > repHead && dp[repQueue[repTail - 1]!]! >= dpJ) repTail -= 1
    repQueue[repTail] = j
    repTail += 1
    const minRepJ = Math.max(runStart, i - MAX_RUN)
    while (repQueue[repHead]! < minRepJ) repHead += 1

    const litJ = litQueue[litHead]!
    const litCost = dp[litJ]! + 1 + (i - litJ) * bytesPerPixel
    const repJ = repQueue[repHead]!
    const repCost = dp[repJ]! + 1 + bytesPerPixel

    if (repCost <= litCost) {
      dp[i] = repCost
      prev[i] = repJ
      isRepeat[i] = 1
    } else {
      dp[i] = litCost
      prev[i] = litJ
      isRepeat[i] = 0
    }
  }

  // Reconstruct packet boundaries in reverse order
  const starts: number[] = []
  const ends: number[] = []
  const repeats: number[] = []
  for (let cur = count; cur > 0; cur = prev[cur]!) {
    starts.push(prev[cur]!)
    ends.push(cur)
    repeats.push(isRepeat[cur]!)
  }

  const output = new Uint8Array(dp[count]!)
  let outPos = 0
  for (let p = starts.length - 1; p >= 0; p -= 1) {
    const start = starts[p]!
    const runCount = ends[p]! - start
    if (repeats[p]) {
      output[outPos++] = runCount
      const src = start * bytesPerPixel
      for (let b = 0; b < bytesPerPixel; b += 1) output[outPos++] = data[src + b] ?? 0
    } else {
      output[outPos++] = 0x80 | runCount
      const byteLen = runCount * bytesPerPixel
      const src = start * bytesPerPixel
      output.set(data.subarray(src, src + byteLen), outPos)
      outPos += byteLen
    }
  }
  return output
}

function encodeRleV1Legacy(data: Uint8Array, bytesPerPixel: number): Uint8Array {
  const output: number[] = []
  for (let offset = 0; offset < data.length;) {
    let count = 1
    while (
      count < MAX_RUN
      && offset + (count + 1) * bytesPerPixel <= data.length
      && equalPixel(data, offset, offset + count * bytesPerPixel, bytesPerPixel)
    ) {
      count += 1
    }
    output.push(count)
    for (let byte = 0; byte < bytesPerPixel; byte += 1) output.push(data[offset + byte] ?? 0)
    offset += count * bytesPerPixel
  }
  return Uint8Array.from(output)
}

/**
 * RLE for multi-byte pixels (docs/protocol/face-previews.md §1.3): a control byte below 0x80 repeats the next pixel
 * that many times; 0x80 | n copies n literal pixels. Uses optimal DP by default; pass optimal=false for legacy repeat-only.
 */
export function encodeRleV1(data: Uint8Array, bytesPerPixel: number, optimal = true): Uint8Array {
  if (bytesPerPixel < 1 || data.length % bytesPerPixel !== 0) {
    throw new Error(`RLE v1 input length ${data.length} is not divisible by bpp ${bytesPerPixel}`)
  }
  return optimal ? encodeRleOptimal(data, bytesPerPixel) : encodeRleV1Legacy(data, bytesPerPixel)
}

export function decodeRleV1(encoded: Uint8Array, expectedLength: number, bytesPerPixel: number): Uint8Array {
  const output = new Uint8Array(expectedLength)
  let inputOffset = 0
  let outputOffset = 0

  while (inputOffset < encoded.length && outputOffset < output.length) {
    const control = encoded[inputOffset++] ?? 0
    const count = control & MAX_RUN
    if (count === 0) throw new Error('RLE v1 contains a zero-length packet')

    if ((control & 0x80) === 0) {
      if (inputOffset + bytesPerPixel > encoded.length) throw new Error('Truncated RLE v1 repeat packet')
      const pixel = encoded.subarray(inputOffset, inputOffset + bytesPerPixel)
      inputOffset += bytesPerPixel
      for (let repeat = 0; repeat < count; repeat += 1) {
        if (outputOffset + bytesPerPixel > output.length) throw new Error('RLE v1 expands beyond its declared size')
        output.set(pixel, outputOffset)
        outputOffset += bytesPerPixel
      }
    } else {
      const literalLength = count * bytesPerPixel
      if (inputOffset + literalLength > encoded.length || outputOffset + literalLength > output.length) {
        throw new Error('Truncated RLE v1 literal packet')
      }
      output.set(encoded.subarray(inputOffset, inputOffset + literalLength), outputOffset)
      inputOffset += literalLength
      outputOffset += literalLength
    }
  }

  if (outputOffset !== expectedLength) throw new Error(`RLE v1 produced ${outputOffset} bytes; expected ${expectedLength}`)
  return output
}

function encodeRleV2Legacy(data: Uint8Array): Uint8Array {
  const output: number[] = []
  let offset = 0

  while (offset < data.length) {
    let repeat = 1
    while (repeat < MAX_RUN && offset + repeat < data.length && data[offset + repeat] === data[offset]) repeat += 1

    if (repeat >= 3) {
      output.push(repeat, data[offset] ?? 0)
      offset += repeat
      continue
    }

    const literalStart = offset
    offset += repeat
    while (offset < data.length && offset - literalStart < MAX_RUN) {
      let nextRepeat = 1
      while (nextRepeat < 3 && offset + nextRepeat < data.length && data[offset + nextRepeat] === data[offset]) nextRepeat += 1
      if (nextRepeat >= 3) break
      offset += Math.min(nextRepeat, MAX_RUN - (offset - literalStart))
    }
    const literalLength = offset - literalStart
    output.push(0x80 | literalLength)
    for (let index = literalStart; index < offset; index += 1) output.push(data[index] ?? 0)
  }

  return Uint8Array.from(output)
}

/** RLE for palette indices (one byte per unit), same packet rules as above. Uses optimal DP by default. */
export function encodeRleV2(data: Uint8Array, optimal = true): Uint8Array {
  return optimal ? encodeRleOptimal(data, 1) : encodeRleV2Legacy(data)
}

export function decodeRleV2(encoded: Uint8Array, expectedLength: number): Uint8Array {
  const output = new Uint8Array(expectedLength)
  let inputOffset = 0
  let outputOffset = 0

  while (inputOffset < encoded.length && outputOffset < output.length) {
    const control = encoded[inputOffset++] ?? 0
    const count = control & MAX_RUN
    if (count === 0) throw new Error('RLE v2 contains a zero-length packet')

    if ((control & 0x80) !== 0) {
      if (inputOffset + count > encoded.length || outputOffset + count > output.length) throw new Error('Truncated RLE v2 literal packet')
      output.set(encoded.subarray(inputOffset, inputOffset + count), outputOffset)
      inputOffset += count
      outputOffset += count
    } else {
      if (inputOffset >= encoded.length || outputOffset + count > output.length) throw new Error('Truncated RLE v2 repeat packet')
      output.fill(encoded[inputOffset++] ?? 0, outputOffset, outputOffset + count)
      outputOffset += count
    }
  }

  if (outputOffset !== expectedLength) throw new Error(`RLE v2 produced ${outputOffset} bytes; expected ${expectedLength}`)
  return output
}