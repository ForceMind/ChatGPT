import { Fragment, useEffect, useMemo, useRef, useState } from 'react';
import type { Conversation, LibraryFile, LibraryNode } from '../../shared/conversations';
import { Icon } from '../icons';

const timestamp = new Intl.DateTimeFormat('zh-CN', {
  month: 'short',
  day: 'numeric',
  hour: '2-digit',
  minute: '2-digit'
});
export const dateTime = (time: number | null) =>
  time !== null && Number.isFinite(time) && Math.abs(time) <= 8.64e15 ? timestamp.format(time) : '日期未知';
export const attachmentState: Record<LibraryFile['state'], string> = {
  available: '已保存到本地',
  missing: '导出包未包含文件',
  'reference-only': '仅有来源引用',
  failed: '读取失败'
};

export function ancestry(nodes: Map<string, LibraryNode>, id: string): LibraryNode[] {
  const seen = new Set<string>();
  const result: LibraryNode[] = [];
  let cursor: string | null = id;
  while (cursor && !seen.has(cursor)) {
    seen.add(cursor);
    const node = nodes.get(cursor);
    if (!node) break;
    result.push(node);
    cursor = node.parent;
  }
  return result.reverse();
}

export function branchFor(conversation: Conversation, match?: string, hint?: number) {
  const nodes = new Map(conversation.nodes.map((node) => [node.id, node]));
  if (!match || !nodes.has(match)) return conversation.current || conversation.leaves[0] || '';
  const proposed = hint === undefined ? conversation.current : conversation.leaves[hint];
  if (proposed && ancestry(nodes, proposed).some((node) => node.id === match)) return proposed;
  return conversation.leaves.find((leaf) => ancestry(nodes, leaf).some((node) => node.id === match)) ?? match;
}

export function Highlight({ text, term }: { text: string; term: string }) {
  if (!term) return text;
  const escaped = term.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return text
    .split(new RegExp('(' + escaped + ')', 'giu'))
    .map((piece, index) => (index % 2 ? <mark key={index}>{piece}</mark> : <Fragment key={index}>{piece}</Fragment>));
}

type ReaderProps = {
  conversation: Conversation;
  profileName: string;
  selectedLeaf: string;
  match?: string;
  term: string;
  reportAvailable: boolean;
  onLocate: (leaf: string, node?: string) => void;
  onPreview: (file: LibraryFile) => void;
  onTags: (tags: string[]) => Promise<boolean>;
  onOpen: () => void;
  onShowReport: () => void;
};

function displayable(node: LibraryNode) {
  return node.text.length > 0 || node.files.length > 0;
}

export function Reader({
  conversation,
  profileName,
  selectedLeaf,
  match,
  term,
  reportAvailable,
  onLocate,
  onPreview,
  onTags,
  onOpen,
  onShowReport
}: ReaderProps) {
  const { id, nodes, leaves, title, workspace, issues, observed, updated, tags, remoteId } = conversation;
  const [tagDraft, setTagDraft] = useState<string>();
  const [savingTags, setSavingTags] = useState(false);
  const [feedback, setFeedback] = useState('');
  const messageRefs = useRef(new Map<string, HTMLElement>());
  const messageScroll = useRef<HTMLDivElement>(null);
  const map = useMemo(() => new Map(nodes.map((node) => [node.id, node])), [nodes]);
  const chain = useMemo(() => ancestry(map, selectedLeaf).filter(displayable), [map, selectedLeaf]);
  const files = useMemo(
    () => [...new Map(chain.flatMap((node) => node.files).map((file) => [file.id, file])).values()],
    [chain]
  );
  const branchIndex = leaves.indexOf(selectedLeaf);
  const timeline = useMemo(() => {
    const first = chain[0];
    const events = leaves
      .map((leaf, index) => ({ leaf, index, message: map.get(leaf) }))
      .filter(({ message }) => Boolean(message && displayable(message)));
    return { first, events };
  }, [leaves, map, chain]);

  useEffect(() => {
    if (!match) {
      messageScroll.current?.scrollTo({ top: 0 });
      return;
    }
    messageRefs.current.get(match)?.scrollIntoView({ block: 'center' });
  }, [id, selectedLeaf, match]);

  const originalAvailable = Boolean(remoteId && workspace !== '待绑定资料');
  return (
    <>
      <header className="cv-reader-header">
        <div className="cv-reader-title">
          <h2>
            <Highlight text={title} term={term} />
          </h2>
          {tags[0] && <span className="cv-token">{tags[0]}</span>}
        </div>
        <button
          type="button"
          className="cv-control"
          onClick={onOpen}
          disabled={!originalAvailable}
          title={originalAvailable ? undefined : '这条记录没有可打开的已绑定原会话'}
        >
          <Icon name="external" size={16} /> 打开原会话
        </button>
        <p className="cv-provenance">
          {profileName} · {workspace === 'unknown' || !workspace ? '工作区未标明' : workspace} · 官方导出包 · 记录截至{' '}
          {dateTime(updated)} · {issues.length ? '来源记录有缺口' : '正文已导入'}
        </p>
      </header>
      <div className="cv-reader-body">
        <div className="cv-messages" ref={messageScroll}>
          {issues.length > 0 && (
            <details className="cv-recovery">
              <summary>查看来源记录的缺口</summary>
              <ul>
                {issues.map((issue, index) => (
                  <li key={index}>{issue}</li>
                ))}
              </ul>
            </details>
          )}
          {chain.length === 0 && <p className="cv-placeholder">当前分支没有可阅读的消息。</p>}
          {chain.map((node) => (
            <article
              key={node.id}
              className={'cv-message' + (node.role === 'user' ? ' cv-message-user' : '')}
              data-hit={match === node.id || undefined}
              ref={(element) => {
                if (element) messageRefs.current.set(node.id, element);
                else messageRefs.current.delete(node.id);
              }}
              aria-label={node.role === 'user' ? '用户消息' : node.role === 'assistant' ? 'ChatGPT 消息' : '其他消息'}
            >
              <header>
                <strong>{node.role === 'assistant' ? 'ChatGPT' : node.role === 'user' ? '你' : node.role}</strong>
                <span>{dateTime(node.time)}</span>
              </header>
              {node.files.length > 0 && (
                <div className="cv-message-files">
                  {node.files.map((file) => (
                    <button
                      key={file.id}
                      type="button"
                      className="cv-control cv-file-preview"
                      onClick={() => onPreview(file)}
                      disabled={file.state !== 'available'}
                    >
                      <Icon name="folder" size={16} />
                      <span>
                        {file.name}
                        <small>{attachmentState[file.state]}</small>
                      </span>
                    </button>
                  ))}
                </div>
              )}
              {node.text && (
                <div className="cv-message-text">
                  <Highlight text={node.text} term={term} />
                </div>
              )}
              {node.text && (
                <button
                  type="button"
                  className="cv-link cv-copy"
                  onClick={() => {
                    void navigator.clipboard.writeText(node.text).then(
                      () => setFeedback('已复制消息'),
                      () => setFeedback('复制失败，可选中文本后手动复制。')
                    );
                  }}
                >
                  复制
                </button>
              )}
            </article>
          ))}
          {leaves.length > 1 && (
            <nav className="cv-branch" aria-label="会话分支">
              <span>分支</span>
              <button
                type="button"
                className="cv-icon"
                aria-label="上一分支"
                disabled={branchIndex <= 0}
                onClick={() => onLocate(leaves[branchIndex - 1])}
              >
                <Icon name="back" size={16} />
              </button>
              <span aria-live="polite">
                {branchIndex >= 0 ? branchIndex + 1 : '当前节点'} / {leaves.length}
              </span>
              <button
                type="button"
                className="cv-icon"
                aria-label="下一分支"
                disabled={branchIndex + 1 >= leaves.length}
                onClick={() => onLocate(leaves[branchIndex + 1])}
              >
                <Icon name="forward" size={16} />
              </button>
            </nav>
          )}
          <footer className="cv-copy-footer">
            <strong>本地只读副本</strong>
            <span>如需继续聊天，请打开原会话。</span>
          </footer>
          <div className="cv-visually-hidden" role="status">
            {feedback}
          </div>
        </div>

        <aside className="cv-details" aria-label="会话详情">
          <h3>会话详情</h3>
          <section>
            <h4>本地标签</h4>
            <div className="cv-tags">
              {tags.map((tag) => (
                <span className="cv-token" key={tag}>
                  {tag}
                  <button
                    type="button"
                    className="cv-icon"
                    aria-label={'移除标签 ' + tag}
                    disabled={savingTags}
                    onClick={() => {
                      setSavingTags(true);
                      void onTags(tags.filter((item) => item !== tag)).finally(() => setSavingTags(false));
                    }}
                  >
                    <Icon name="close" size={12} />
                  </button>
                </span>
              ))}
              {tagDraft === undefined && (
                <button
                  type="button"
                  className="cv-control cv-icon"
                  aria-label="添加标签"
                  onClick={() => setTagDraft('')}
                >
                  <Icon name="plus" size={16} />
                </button>
              )}
            </div>
            {tagDraft !== undefined && (
              <form
                className="cv-tag-form"
                onSubmit={(event) => {
                  event.preventDefault();
                  if (!tagDraft.trim()) return;
                  setSavingTags(true);
                  void onTags([...new Set([...tags, tagDraft.trim()])])
                    .then((ok) => {
                      if (ok) setTagDraft(undefined);
                    })
                    .finally(() => setSavingTags(false));
                }}
              >
                <input
                  aria-label="标签名称"
                  maxLength={40}
                  value={tagDraft}
                  onChange={(event) => setTagDraft(event.target.value)}
                />
                <button type="submit" className="cv-control" disabled={!tagDraft.trim() || savingTags}>
                  添加
                </button>
                <button
                  type="button"
                  className="cv-icon"
                  aria-label="取消添加标签"
                  onClick={() => setTagDraft(undefined)}
                >
                  <Icon name="close" size={15} />
                </button>
              </form>
            )}
          </section>
          <section>
            <h4>
              附件 <span>{files.length}</span>
            </h4>
            {files.length === 0 && <p className="cv-muted">此分支没有附件记录</p>}
            <ul className="cv-attachments">
              {files.map((file) => (
                <li key={file.id}>
                  <span className="cv-attachment-icon">
                    <Icon name="folder" size={16} />
                  </span>
                  <span>
                    <strong title={file.name}>{file.name}</strong>
                    <small>{attachmentState[file.state]}</small>
                  </span>
                  {file.state === 'available' && (
                    <button type="button" className="cv-link" onClick={() => onPreview(file)}>
                      预览
                    </button>
                  )}
                </li>
              ))}
            </ul>
          </section>
          <section>
            <h4>时间线</h4>
            <ol className="cv-timeline">
              {timeline.first && (
                <li>
                  <button type="button" className="cv-link" onClick={() => onLocate(selectedLeaf, timeline.first?.id)}>
                    分支起始消息
                    <small>{dateTime(timeline.first.time)}</small>
                  </button>
                </li>
              )}
              {timeline.events.length > 1 &&
                timeline.events.map(({ leaf, index, message }) => (
                  <li key={leaf}>
                    <button type="button" className="cv-link" onClick={() => onLocate(leaf, leaf)}>
                      分支 {index + 1} · 最新消息
                      <small>{dateTime(message?.time ?? null)}</small>
                    </button>
                  </li>
                ))}
              <li>
                {reportAvailable ? (
                  <button type="button" className="cv-link" onClick={onShowReport}>
                    导入本机<small>{dateTime(observed)}</small>
                  </button>
                ) : (
                  <span>
                    导入本机<small>{dateTime(observed)}</small>
                  </span>
                )}
              </li>
            </ol>
          </section>
        </aside>
      </div>
    </>
  );
}
