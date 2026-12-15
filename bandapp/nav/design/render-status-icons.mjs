// Halo status icons (src/common/status) and the launcher icon (src/common/icon-128.png). Run with node.
// The launcher icon is 128 px, not 192: see bandapp/README.md "Screen sizes".
import sharp from 'sharp'
const out = new URL('../src/common/', import.meta.url).pathname
const phone = c => `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48" width="64" height="64" fill="none"><rect x="14.75" y="6.75" width="18.5" height="34.5" rx="3.25" stroke="${c}" stroke-width="3.5"/><rect x="20" y="9.5" width="8" height="2.5" rx="1.25" fill="${c}"/><circle cx="24" cy="37" r="2" fill="${c}"/></svg>`
const pin = c => `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48" width="64" height="64"><path fill="${c}" fill-rule="evenodd" d="M24 6a13 13 0 0 1 11.4 19.3L24 44 12.6 25.3A13 13 0 0 1 24 6zm0 8a5 5 0 1 0 0 10a5 5 0 1 0 0-10z"/></svg>`
const flag = c => `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48" width="64" height="64"><rect x="11" y="5" width="3.5" height="38" rx="1.75" fill="${c}"/><path fill="${c}" d="M14.5 7H38l-6 8.5 6 8.5H14.5z"/></svg>`
const phoneOff = c => `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48" width="64" height="64" fill="none"><mask id="m"><rect width="48" height="48" fill="white"/><line x1="8" y1="6" x2="40" y2="42" stroke="black" stroke-width="9"/></mask><g mask="url(#m)"><rect x="14.75" y="6.75" width="18.5" height="34.5" rx="3.25" stroke="${c}" stroke-width="3.5"/><rect x="20" y="9.5" width="8" height="2.5" rx="1.25" fill="${c}"/><circle cx="24" cy="37" r="2" fill="${c}"/></g><line x1="8" y1="6" x2="40" y2="42" stroke="${c}" stroke-width="3.5" stroke-linecap="round"/></svg>`
const arrow = 'M20 2h1v1h-1zM20 3h2v1h-2zM20 4h3v1h-3zM20 5h4v1h-4zM20 6h5v1h-5zM20 7h6v1h-6zM20 8h7v1h-7zM13 9h15v1h-15zM11 10h18v1h-18zM10 11h20v1h-20zM9 12h19v1h-19zM9 13h18v1h-18zM8 14h6v1h-6zM20 14h6v1h-6zM8 15h5v1h-5zM20 15h5v1h-5zM8 16h5v1h-5zM20 16h4v1h-4zM8 17h4v1h-4zM20 17h3v1h-3zM7 18h6v1h-6zM20 18h2v1h-2zM7 19h6v1h-6zM20 19h1v1h-1zM7 20h6v1h-6zM7 21h6v1h-6zM7 22h6v1h-6zM7 23h6v1h-6zM7 24h6v1h-6zM7 25h6v1h-6zM7 26h6v1h-6zM7 27h6v1h-6zM7 28h6v1h-6zM7 29h6v1h-6z'
const logo = `<svg xmlns="http://www.w3.org/2000/svg" width="128" height="128" viewBox="0 0 192 192"><circle cx="96" cy="96" r="96" fill="#3ee08f"/><svg x="32" y="40" width="128" height="128" viewBox="0 0 32 32"><path fill="#000000" d="${arrow}"/></svg></svg>`
const jobs = [
  ['status/phone.png', phone('#8c8c8c')],
  ['status/pin.png', pin('#3ee08f')],
  ['status/flag.png', flag('#000000')],
  ['status/phone-off.png', phoneOff('#d6d6d6')],
  ['icon-128.png', logo],
]
for (const [name, svg] of jobs) {
  await sharp(Buffer.from(svg)).ensureAlpha().png({ palette: false, compressionLevel: 9 }).toFile(out + name)
}
console.log('ok')
