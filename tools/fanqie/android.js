// 与插件入口一起打包。只有内置代码可以调用桥，网页登录在另一个 WebView 中进行。
const pending = new Map();
let serial = 0;
const to64 = data => Buffer.from(data).toString('base64');
window.finishRequest = (id, result) => {
  const wait = pending.get(id);
  if (!wait) return;
  pending.delete(id);
  if (!result) return wait.reject(new Error('网络请求失败，请重试'));
  const body = [204, 205, 304].includes(result.status) ? null : Buffer.from(result.data, 'base64');
  const response = new Response(body, {status: result.status});
  response.headers.getSetCookie = () => result.cookies;
  wait.resolve(response);
};
window.fetch = (url, {headers = {}, method = 'GET', body, signal} = {}) => new Promise((resolve, reject) => {
  const id = ++serial;
  pending.set(id, {resolve, reject});
  signal?.addEventListener('abort', () => window.finishRequest(id, null), {once: true});
  Android.request(id, String(url), method, JSON.stringify(headers), body == null ? '' : to64(body));
});
const settings = new Map();
window.host = {
  storage: {
    get: key => JSON.parse(Android.get(key)),
    set: (key, value) => Android.set(key, JSON.stringify(value)),
    remove: key => Android.set(key, 'null'),
  },
  setting: key => settings.get(key),
  crypto: {randomHex: () => Buffer.from(crypto.getRandomValues(new Uint8Array(32))).toString('hex')},
};

async function androidCall(method, a) {
  const id = String(a.id || '');
  switch (method) {
    case 'search': {
      const {books} = await withClient(c => c.search(a.query, {
        tab: a.text ? SEARCH_TABS.book : SEARCH_TABS.audio, offset: a.offset || 0, count: 20,
      }));
      return {shows: books.map(toShow), more: books.length >= 20};
    }
    case 'suggest': return {items: await suggest(a)};
    case 'browse': {
      const page = await browse(a);
      const first = page.sections?.[0];
      // 桌面插件把部分网络失败也放进空列表提示，安卓端要给出重试入口。
      if (!first || (first.empty && !/^(登录|书架还是空的|书架里还没有听书版|榜单暂时没有内容)/.test(first.empty))) {
        throw new Error('无法读取书单');
      }
      return page;
    }
    case 'detail': {
      const {book, chapters} = await catalogueOf(id);
      const raw = book.raw || {};
      const originals = idListOf(raw.related_novel_bookid);
      return {...toShow(book), description: showDescription(book),
        audio: idListOf(raw.related_audio_bookids),
        plain: book.bookType === '0' ? id : originals.length === 1 ? originals[0] : '',
        recorded: book.bookType === '1',
        tones: String(raw.tones || '').match(/\d{1,24}/g) || [],
        chapters: chapters.map(c => ({id: String(c.itemId), name: c.title}))};
    }
    case 'related': return {shows: await relatedShows((await catalogueOf(id)).book, id)};
    case 'audio':
      try { return await audioInfo(id, a.chapter, a.tone, a.quality || 'high'); }
      catch (err) {
        if (String(err.code) === '101019') return {toneUnavailable: true};
        throw err;
      }
    case 'subtitle':
      settings.set(`tone:${id}`, a.tone);
      return lyrics({id: episodeId(id, a.chapter)});
    case 'account': return account();
    case 'shelf': {
      return {on: (await shelfBookIds()).has(id)};
    }
    case 'favorite':
      try {
        if (a.on) await addToShelf(id); else await removeFromShelf(id);
      } finally { forgetLiked(); }
      return {};
    case 'comments': return bookCommentPage(id, a.offset || 0);
    case 'likeComment': await likeComment({...a, trackId: id}); return {};
    case 'postComment': return postComment({...a, trackId: id});
    case 'station': return {items: await stationNext({id})};
    default: throw new Error('不支持的听书操作');
  }
}
window.callPlugin = async (serial, method, args) => {
  try {
    Android.finish(serial, JSON.stringify((await androidCall(method, args)) || {}), '');
  } catch (err) {
    // 原始错误可能带请求地址、用户输入或登录信息。
    const message = err.code === 'signIn' ? '请先登录番茄小说' :
      String(err.code) === '101019' ? '本章不支持这个音色' :
      method === 'audio' ? '本章暂时无法播放' : '番茄请求失败，请重试';
    Android.finish(serial, '', message);
  }
};
Android.ready();
