import { parentPort, workerData } from 'node:worker_threads';
import { LibraryStore } from './conversations/store';
import { Vault } from './conversations/vault';
import type { LibraryRequest, LibraryResult } from '../shared/conversations';
const port = parentPort!;
const db = new Vault(workerData.dir, Buffer.from(workerData.key));
workerData.key.fill(0);
const store = new LibraryStore(db);
let choosing = false;
port.on('message', async ({ seq, r, paths }: { seq: number; r: LibraryRequest; paths?: string[] }) => {
  let result: LibraryResult;
  try {
    if (choosing && r.op !== 'status') result = { error: '请等待来源检查完成。' };
    else if (r.op === 'choose' && paths) {
      choosing = true;
      try {
        result = await store.choose(paths);
      } finally {
        choosing = false;
      }
    } else result = store.handle(r);
  } catch (error) {
    const message = error instanceof Error ? error.message : '';
    result = {
      error:
        r.op === 'choose' &&
        /^(请选择|源文件已改变|ZIP |会话 JSON|未找到受支持|分片缺失|导出包总大小|仅支持官方|单个会话|会话数量|JSON )/.test(
          message
        ) &&
        message.length < 100
          ? message
          : '无法读取或写入会话资料，请检查文件、磁盘空间和本机密钥。'
    };
  }
  port.postMessage({ seq, result });
});
