/** Finding songs, albums and artists for the web app's music page, from Apple's free iTunes catalogue. */

export type Found =
  | { kind: "song"; title: string; artist: string; album: string; art: string; duration: number }
  | { kind: "album"; title: string; artist: string; art: string; year: string }
  | { kind: "artist"; artist: string; genre: string };

const ENTITY = { songs: "song", albums: "album", artists: "musicArtist" } as const;
export type Kind = keyof typeof ENTITY;

/** Bigger artwork than the 100-pixel thumbnails the search gives. */
const big = (url: unknown) => (typeof url === "string" ? url.replace(/\/\d+x\d+bb\./, "/300x300bb.") : "");

export async function search(query: string, kind: Kind, country: string): Promise<Found[]> {
  const url = new URL("https://itunes.apple.com/search");
  url.search = new URLSearchParams({ term: query, media: "music", entity: ENTITY[kind], limit: "25", country }).toString();
  // The same search from anyone is the same answer, so keep it for a day.
  const cache = caches.default;
  const key = new Request(url.toString());
  let response = await cache.match(key);
  if (!response) {
    const fresh = await fetch(url.toString(), { headers: { "User-Agent": "Nook web app" } });
    if (!fresh.ok) throw new Error(`catalogue answered ${fresh.status}`);
    response = new Response(await fresh.text(), { headers: { "Content-Type": "application/json", "Cache-Control": "public, max-age=86400" } });
    await cache.put(key, response.clone());
  }
  const results: any[] = ((await response.json()) as any)?.results ?? [];
  const seen = new Set<string>();
  const found: Found[] = [];
  for (const r of results) {
    let item: Found | null = null;
    if (kind === "songs" && r.wrapperType === "track" && r.trackName) {
      item = { kind: "song", title: r.trackName, artist: r.artistName ?? "", album: r.collectionName ?? "", art: big(r.artworkUrl100), duration: r.trackTimeMillis ?? 0 };
    } else if (kind === "albums" && r.wrapperType === "collection" && r.collectionName) {
      item = { kind: "album", title: r.collectionName, artist: r.artistName ?? "", art: big(r.artworkUrl100), year: String(r.releaseDate ?? "").slice(0, 4) };
    } else if (kind === "artists" && r.wrapperType === "artist" && r.artistName) {
      item = { kind: "artist", artist: r.artistName, genre: r.primaryGenreName ?? "" };
    }
    if (!item) continue;
    // The same song turns up on several albums; show it once.
    const id = item.kind === "artist" ? item.artist.toLowerCase() : `${item.title}\n${item.artist}`.toLowerCase();
    if (seen.has(id)) continue;
    seen.add(id);
    found.push(item);
  }
  return found;
}
