// 在内存里执行自用包的脚本，Android.request 只接受测试替身的请求，绝不联网。
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { test } from 'node:test';
import vm from 'node:vm';

const bundle = await readFile(new URL('../../app/.fanqie/assets/fanqie.js', import.meta.url), 'utf8');
const book = '9876543210987654321';
const chapter = '8765432109876543210';
const review = '1234567890123456789';

function fixture(signedIn = true, status = 200) {
  const calls = [];
  let result;
  const Android = {
    ready() {},
    set() {},
    get(key) {
      return JSON.stringify(signedIn && key === 'fanqie.web.cookie' ? 'sessionid=test' : null);
    },
    request(id, url, method, headers, data) {
      const path = new URL(url).pathname;
      // 匿名设备注册发送二进制数据，书架和书评才使用 JSON 请求体。
      const register = path === '/service/2/device_register/';
      const body = data && !register ? JSON.parse(Buffer.from(data, 'base64').toString()) : null;
      calls.push({path, method, body});
      const payload = {
        '/reading/bookapi/directory/all_items/v': {
          book_info: {book_id: book, book_name: '测试录音', book_type: '1',
            related_novel_bookid: '[1111111111111111111, 2222222222222222222]'},
          item_data_list: [{item_id: chapter, title: '第一集'}],
        },
        '/api/user/info/v2': {user_id: '12345', name: '测试'},
        '/reading/bookapi/bookshelf/info/v:version/': {book_shelf_info: [{book_id: book}]},
        '/reading/ugc/novel_comment/book/v1': {comment: [{comment_id: review, text: '书评', digg_count: 8}]},
        '/reading/ugc/novel_comment/add/v:version/': {comment_id: review},
      }[path] || {};
      const result = register ? {device_id_str: '1001', install_id_str: '2002'} : {code: 0, data: payload};
      if (path.includes('/audio/playinfo/')) result.code = 101019;
      const response = Buffer.from(JSON.stringify(result)).toString('base64');
      env.finishRequest(id, {data: response, status, cookies: []});
    },
    finish(id, value, error) { result = error ? {error} : JSON.parse(value); },
  };
  const env = {Android, crypto, URL, URLSearchParams, Response, TextEncoder, TextDecoder, atob, btoa,
    AbortController, setTimeout, clearTimeout};
  env.window = env;
  vm.runInNewContext(bundle, env);
  return {calls, async call(method, args = {}) {
    result = null;
    await env.callPlugin(1, method, {id: book, ...args});
    return result;
  }};
}

test('只在平台明确拒绝音色时允许切回默认音色', async () => {
  const args = {chapter, tone: '12'};
  assert.deepEqual(await fixture(false).call('audio', args), {toneUnavailable: true});
  assert.ok((await fixture(false, 503).call('audio', args)).error);
});

test('游客书架提示和网络故障能区分，书评成功允许空响应', async () => {
  const guest = fixture(false);
  for (const page of ['shelf', 'listen']) {
    assert.match((await guest.call('browse', {page})).sections[0].empty, /登录/);
  }
  assert.equal(guest.calls.length, 0);
  const offline = fixture(true, 503);
  assert.ok((await offline.call('browse', {page: 'shelf'})).error);
  const empty = fixture(true, 204);
  assert.ok(!(await empty.call('likeComment', {commentId: review, on: true})).error);
  assert.equal(empty.calls.length, 1);
});

test('续听保留录音版和分集的长编号，多本原书时不猜书架目标', async () => {
  const {call} = fixture(false);
  const detail = await call('detail');
  assert.equal(detail.recorded, true);
  assert.equal(detail.id, book);
  assert.equal(detail.chapters[0].id, chapter);
  assert.equal(detail.plain, '');
});

test('只读请求保留长编号，登录和读取书架不会上传进度', async () => {
  const {calls, call} = fixture();
  assert.equal((await call('account')).id, '12345');
  assert.equal((await call('shelf')).on, true);
  const list = await call('comments');
  assert.equal(list.comments[0].id, review);
  assert.equal(list.comments[0].likes, 8);
  assert.deepEqual(calls.map(c => c.method), ['GET', 'GET', 'GET']);
});

test('书架增删、书评和点赞仅按明确操作各写一次', async () => {
  const {calls, call} = fixture();
  await call('favorite', {on: true});
  await call('favorite', {on: false});
  await call('likeComment', {on: true, commentId: review});
  await call('likeComment', {on: false, commentId: review});
  const post = await call('postComment', {text: '书评测试'});
  assert.equal(post.id, review);
  assert.deepEqual(calls.map(c => c.path), [
    '/reading/bookapi/bookshelf/add/v:version/', '/reading/bookapi/bookshelf/delete/v:version/',
    '/reading/ugc/novel_comment/digg/v:version/', '/reading/ugc/novel_comment/digg/v:version/',
    '/reading/ugc/novel_comment/add/v:version/',
  ]);
  assert.ok(calls.every(c => c.method === 'POST'));
  for (const {body} of calls.slice(0, 2)) assert.equal(body.identify_data[0].book_id, book);
  assert.equal(calls[2].body.comment_id, review);
  assert.deepEqual(calls.slice(2, 4).map(c => c.body.digg_type), [1, 3]);
  assert.equal(calls[4].body.group_id, book);
});

test('游客不能写，失败时不重发', async () => {
  const guest = fixture(false);
  for (const method of ['favorite', 'likeComment', 'postComment']) {
    assert.ok((await guest.call(method, {on: true, text: '测试', commentId: review})).error);
  }
  assert.equal(guest.calls.length, 0);
  const failed = fixture(true, 503);
  assert.ok((await failed.call('favorite', {on: true})).error);
  assert.equal(failed.calls.length, 1);
});
