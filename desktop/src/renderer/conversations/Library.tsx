import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import type {
  Conversation,
  ImportStatus,
  LibraryFile,
  LibraryItem,
  LibraryQuery,
  LibraryRequest,
  LibraryResult
} from '../../shared/conversations';
import { Icon } from '../icons';
import { ImportDialog, Modal } from './ImportDialog';
import { Highlight, Reader, branchFor, dateTime } from './Reader';
import './library.css';

const pageSize = 60;
function readableError(error: unknown) {
  return error instanceof Error
    ? error.message.replace(/^Error invoking remote method '[^']+': (?:Error: )?/, '')
    : '会话库暂时不可用，请重试。';
}
function workspaceLabel(workspace: string) {
  return workspace === 'unknown' || !workspace ? '工作区未标明' : workspace;
}

type LibraryProps = {
  mac: boolean;
  profileId: string;
  profileName: string;
  profileColor: string;
  onClose: () => void;
};
type Selection = { conversation: Conversation; leaf: string; match?: string };
type ContentDialog =
  | { kind: 'preview'; file: LibraryFile; content?: LibraryResult['preview']; error?: string }
  | { kind: 'report'; job?: ImportStatus; error?: string };

export function Library(props: LibraryProps) {
  return <ProfileLibrary key={props.profileId} {...props} />;
}

function ProfileLibrary({ mac, profileId, profileName, profileColor, onClose }: LibraryProps) {
  const [query, setQuery] = useState<LibraryQuery>({ text: '', workspace: '' });
  const [items, setItems] = useState<LibraryItem[]>([]);
  const [total, setTotal] = useState(0);
  const [workspaces, setWorkspaces] = useState<string[]>([]);
  const [tags, setTags] = useState<string[]>([]);
  const [view, setView] = useState<'all' | 'timeline' | 'tags'>('all');
  const [filtersOpen, setFiltersOpen] = useState(false);
  const [selection, setSelection] = useState<Selection>();
  const [reading, setReading] = useState(false);
  const [loading, setLoading] = useState(true);
  const [listError, setListError] = useState('');
  const [error, setError] = useState('');
  const [job, setJob] = useState<ImportStatus>();
  const [busy, setBusy] = useState(false);
  const [showReport, setShowReport] = useState(false);
  const [importOpen, setImportOpen] = useState(false);
  const [dialog, setDialog] = useState<ContentDialog>();
  const [refresh, setRefresh] = useState(0);
  const search = useRef<HTMLInputElement>(null);
  const readSequence = useRef(0);
  const dialogSequence = useRef(0);
  const operationBusy = useRef(false);
  const operationEpoch = useRef(0);
  const mounted = useRef(true);
  const closeRef = useRef(onClose);
  closeRef.current = onClose;

  const term = query.text.trim();
  const offset = query.offset ?? 0;
  const selectedId = selection?.conversation.id;
  const selectedWorkspace = selection?.conversation.workspace;
  const filtersActive = Boolean(query.role || query.date || query.tag || query.files);
  const matches = term || filtersActive;
  const selectedIndex = items.findIndex(
    (item) => item.id === selectedId && item.workspace === selectedWorkspace && item.match === selection?.match
  );

  const call = useCallback(
    async (request: LibraryRequest) => {
      const result = await window.profiles.library(profileId, request);
      if (result.error) throw Error(result.error);
      return result;
    },
    [profileId]
  );

  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  useEffect(() => {
    let active = true;
    const timer = window.setTimeout(
      () => {
        setLoading(true);
        setListError('');
        void call({ op: 'list', query: { ...query, text: term } }).then(
          (result) => {
            if (!active) return;
            const scopes = result.workspaces ?? [];
            setWorkspaces(scopes);
            if (!query.workspace && scopes[0]) {
              setQuery((current) => ({ ...current, workspace: current.workspace || scopes[0], offset: 0 }));
              return;
            }
            setItems(result.items ?? []);
            setTotal(result.total ?? 0);
            setTags(result.tags ?? []);
            setLoading(false);
          },
          (failure: unknown) => {
            if (!active) return;
            setItems([]);
            setTotal(0);
            setListError(readableError(failure));
            setLoading(false);
          }
        );
      },
      term ? 180 : 0
    );
    return () => {
      active = false;
      window.clearTimeout(timer);
    };
  }, [call, query, refresh, term]);

  useEffect(() => {
    let active = true;
    const epoch = operationEpoch.current;
    void call({ op: 'status' }).then(
      ({ job: current }) => {
        if (active && epoch === operationEpoch.current) setJob(current);
      },
      () => {
        // The list or an explicit action reports unavailable storage.
      }
    );
    return () => {
      active = false;
    };
  }, [call]);

  const running = job?.stage === 'running';
  useEffect(() => {
    if (!running) return;
    let active = true;
    let timer: number | undefined;
    const poll = async () => {
      try {
        if (!operationBusy.current) {
          const epoch = operationEpoch.current;
          const result = await call({ op: 'status' });
          if (!active) return;
          if (!operationBusy.current && epoch === operationEpoch.current) {
            setJob(result.job);
            if (result.job?.stage !== 'running') {
              setRefresh((current) => current + 1);
              return;
            }
          }
        }
      } catch {
        // A temporarily unavailable worker can answer the next status request.
      }
      if (active) timer = window.setTimeout(() => void poll(), 900);
    };
    timer = window.setTimeout(() => void poll(), 900);
    return () => {
      active = false;
      if (timer !== undefined) window.clearTimeout(timer);
    };
  }, [call, running]);

  useLayoutEffect(() => {
    function focusSearch() {
      if (dialog || importOpen) return;
      search.current?.focus();
      search.current?.select();
    }
    function closeTop() {
      if (dialog) closeDialog();
      else if (importOpen) setImportOpen(false);
      else closeRef.current();
    }
    function shortcut(event: KeyboardEvent) {
      if (event.defaultPrevented || event.repeat || dialog || importOpen || event.altKey) return;
      if ((mac ? event.metaKey : event.ctrlKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault();
        focusSearch();
      }
      if (event.key === 'Escape') {
        event.preventDefault();
        closeTop();
      }
    }
    window.addEventListener('workbench-search', focusSearch);
    window.addEventListener('workbench-close', closeTop);
    window.addEventListener('keydown', shortcut);
    return () => {
      window.removeEventListener('workbench-search', focusSearch);
      window.removeEventListener('workbench-close', closeTop);
      window.removeEventListener('keydown', shortcut);
    };
  }, [dialog, importOpen, mac]);

  function changeQuery(fields: Partial<LibraryQuery>) {
    setLoading(true);
    setQuery((current) => ({ ...current, offset: 0, ...fields }));
  }
  function changeWorkspace(workspace: string) {
    readSequence.current += 1;
    setReading(false);
    setSelection(undefined);
    closeDialog();
    changeQuery({ workspace, tag: undefined });
  }

  async function chooseConversation(item: LibraryItem) {
    const id = ++readSequence.current;
    closeDialog();
    setReading(true);
    setError('');
    try {
      const result = await call({ op: 'read', id: item.id, workspace: item.workspace });
      if (id !== readSequence.current || !mounted.current) return;
      if (!result.conversation) throw Error('这条会话已不可用。');
      setSelection({
        conversation: result.conversation,
        match: item.match,
        leaf: branchFor(result.conversation, item.match, item.branch)
      });
    } catch (failure) {
      if (id === readSequence.current && mounted.current) setError(readableError(failure));
    } finally {
      if (id === readSequence.current && mounted.current) setReading(false);
    }
  }

  function closeDialog() {
    dialogSequence.current += 1;
    setDialog(undefined);
  }

  async function showContent(file?: LibraryFile) {
    const conversation = selection?.conversation;
    if (!conversation) return;
    const sequence = ++dialogSequence.current;
    const loadingState = file ? { kind: 'preview' as const, file } : { kind: 'report' as const };
    setDialog(loadingState);
    const scope = { id: conversation.id, workspace: conversation.workspace };
    try {
      const result = await call(file ? { op: 'preview', ...scope, file: file.id } : { op: 'report', ...scope });
      if (sequence !== dialogSequence.current || !mounted.current) return;
      if (file)
        setDialog({
          kind: 'preview',
          file,
          content: result.preview,
          error: result.preview ? undefined : '此文件暂无法预览。'
        });
      else
        setDialog({ kind: 'report', job: result.job, error: result.job ? undefined : '没有找到这条会话的导入报告。' });
    } catch (failure) {
      if (sequence === dialogSequence.current && mounted.current)
        setDialog({ ...loadingState, error: readableError(failure) });
    }
  }

  async function importAction(request: LibraryRequest) {
    if (operationBusy.current) return;
    operationBusy.current = true;
    operationEpoch.current += 1;
    setBusy(true);
    setError('');
    try {
      const result = await call(request);
      if (!mounted.current) return;
      if (request.op === 'cancel' || result.job) setJob(result.job);
      if (result.job) {
        setShowReport(true);
        if (result.job.stage === 'done' || result.job.stage === 'paused' || result.job.stage === 'cancelled') {
          setRefresh((current) => current + 1);
        }
      }
    } catch (failure) {
      if (mounted.current) setError(readableError(failure));
    } finally {
      operationBusy.current = false;
      if (mounted.current) setBusy(false);
    }
  }

  async function saveTags(next: string[]) {
    const conversation = selection?.conversation;
    if (!conversation) return false;
    try {
      const result = await call({ op: 'tags', id: conversation.id, workspace: conversation.workspace, tags: next });
      if (!mounted.current) return false;
      if (!result.conversation) throw Error('标签没有保存，请重试。');
      const saved = result.conversation;
      setSelection((current) =>
        current && current.conversation.id === saved.id && current.conversation.workspace === saved.workspace
          ? { ...current, conversation: saved }
          : current
      );
      setRefresh((current) => current + 1);
      return true;
    } catch (failure) {
      if (mounted.current) setError(readableError(failure));
      return false;
    }
  }

  async function openOriginal() {
    const conversation = selection?.conversation;
    if (!conversation) return;
    try {
      await call({ op: 'open', id: conversation.id, workspace: conversation.workspace });
      if (mounted.current) closeRef.current();
    } catch (failure) {
      if (mounted.current) setError(readableError(failure));
    }
  }

  const dates = useMemo(() => {
    const formatter = new Intl.DateTimeFormat('zh-CN', { year: 'numeric', month: 'short', day: 'numeric' });
    return items.map((item) =>
      item.updated === null || !Number.isFinite(item.updated) || Math.abs(item.updated) > 8.64e15
        ? '日期未知'
        : formatter.format(item.updated)
    );
  }, [items]);

  const preview = dialog?.kind === 'preview' ? dialog.content : undefined;
  const safeImage =
    preview?.image && /^data:image\/(?:png|jpeg|webp|gif|bmp);base64,[A-Za-z0-9+/]+=*$/i.test(preview.image)
      ? preview.image
      : undefined;
  const useReport = dialog?.kind === 'report' && dialog.job;
  return (
    <section className="conversation-library" aria-label="会话库">
      <aside className="cv-sidebar" aria-label="查找会话">
        <header>
          <div className="cv-sidebar-title">
            <h1>会话库</h1>
            <button
              type="button"
              className="cv-primary"
              onClick={() => {
                setError('');
                setShowReport(false);
                setImportOpen(true);
              }}
            >
              <Icon name="arrowUp" size={16} /> 导入记录
            </button>
          </div>
          <div className="cv-search">
            <input
              ref={search}
              type="search"
              value={query.text}
              maxLength={240}
              aria-label="搜索标题和消息"
              placeholder="搜索标题和消息"
              onChange={(event) => changeQuery({ text: event.target.value })}
            />
            {query.text ? (
              <button
                type="button"
                className="cv-icon"
                aria-label="清除搜索"
                onClick={() => {
                  changeQuery({ text: '' });
                  search.current?.focus();
                }}
              >
                <Icon name="close" size={15} />
              </button>
            ) : (
              <kbd>{mac ? '⌘ K' : 'Ctrl K'}</kbd>
            )}
          </div>
          <nav className="cv-tabs" aria-label="会话视图">
            {(
              [
                ['all', '全部会话'],
                ['timeline', '时间线'],
                ['tags', '标签']
              ] as const
            ).map(([value, label]) => (
              <button
                key={value}
                type="button"
                aria-pressed={view === value}
                onClick={() => {
                  setView(value);
                  if (query.tag) changeQuery({ tag: undefined });
                }}
              >
                {label}
                {view === value && value === 'all' && !loading ? <small>{total}</small> : null}
              </button>
            ))}
            <button
              type="button"
              className="cv-icon"
              aria-label="筛选"
              aria-expanded={filtersOpen}
              onClick={() => setFiltersOpen(!filtersOpen)}
            >
              <Icon name="settings" size={17} />
            </button>
          </nav>
          {(filtersOpen || workspaces.length > 1) && (
            <div className="cv-filters">
              {workspaces.length > 1 && (
                <label>
                  工作区
                  <select value={query.workspace} onChange={(event) => changeWorkspace(event.target.value)}>
                    {workspaces.map((workspace) => (
                      <option key={workspace} value={workspace}>
                        {workspaceLabel(workspace)}
                      </option>
                    ))}
                  </select>
                </label>
              )}
              {filtersOpen && (
                <>
                  <label>
                    日期
                    <input
                      type="date"
                      value={query.date ?? ''}
                      onChange={(event) => changeQuery({ date: event.target.value || undefined })}
                    />
                  </label>
                  <label>
                    角色
                    <select
                      value={query.role ?? ''}
                      onChange={(event) => changeQuery({ role: event.target.value || undefined })}
                    >
                      <option value="">全部角色</option>
                      <option value="user">用户</option>
                      <option value="assistant">ChatGPT</option>
                    </select>
                  </label>
                  <label className="cv-check">
                    <input
                      type="checkbox"
                      checked={query.files || false}
                      onChange={(event) => changeQuery({ files: event.target.checked || undefined })}
                    />{' '}
                    有附件记录
                  </label>
                </>
              )}
              {filtersActive && (
                <button
                  type="button"
                  className="cv-link"
                  onClick={() => changeQuery({ date: undefined, role: undefined, files: undefined, tag: undefined })}
                >
                  清除筛选
                </button>
              )}
            </div>
          )}
          {view === 'tags' && (
            <div className="cv-tag-picker">
              {tags.length > 0 ? (
                tags.map((tag) => (
                  <button
                    key={tag}
                    type="button"
                    className="cv-token"
                    aria-pressed={query.tag === tag}
                    onClick={() => changeQuery({ tag: query.tag === tag ? undefined : tag })}
                  >
                    {tag}
                  </button>
                ))
              ) : (
                <span className="cv-muted">暂无本地标签</span>
              )}
            </div>
          )}
        </header>
        <div className="cv-list" aria-busy={loading}>
          {listError ? (
            <div className="cv-empty-list">
              <p role="alert">{listError}</p>
              <button type="button" className="cv-control" onClick={() => setRefresh((current) => current + 1)}>
                重试
              </button>
            </div>
          ) : loading ? (
            <p className="cv-empty-list" role="status">
              {term ? '正在搜索本地记录…' : '正在读取会话…'}
            </p>
          ) : items.length === 0 ? (
            <p className="cv-empty-list">{matches ? '没有符合条件的记录。' : '还没有本地会话。'}</p>
          ) : (
            <>
              {matches && <p className="cv-list-summary">当前账号 · {total} 条结果</p>}
              {items.map((item, index) => (
                <div key={JSON.stringify([item.workspace, item.id, item.match, item.branch, index])}>
                  {!matches && view !== 'tags' && (index === 0 || dates[index - 1] !== dates[index]) && (
                    <p className="cv-date-heading">{dates[index]}</p>
                  )}
                  <button
                    type="button"
                    className="cv-list-item"
                    aria-current={index === selectedIndex || undefined}
                    onClick={() => {
                      void chooseConversation(item);
                    }}
                  >
                    <span className="cv-entry-title">
                      <strong>
                        <Highlight text={item.title} term={term} />
                      </strong>
                      <time>{dateTime(item.updated)}</time>
                    </span>
                    {view === 'timeline' && !matches ? (
                      <span className="cv-entry-snippet">{dateTime(item.updated)} · 会话记录</span>
                    ) : (
                      item.snippet && (
                        <span className="cv-entry-snippet">
                          <Highlight text={item.snippet} term={term} />
                        </span>
                      )
                    )}
                    {item.branch !== undefined && <small>分支 {item.branch + 1}</small>}
                  </button>
                </div>
              ))}
            </>
          )}
        </div>
        <footer className="cv-sidebar-footer">
          {total > pageSize && (
            <nav aria-label="搜索结果分页" className="cv-pagination">
              <button
                type="button"
                className="cv-icon"
                disabled={loading || offset === 0}
                aria-label="上一页"
                onClick={() => changeQuery({ offset: Math.max(0, offset - pageSize) })}
              >
                <Icon name="back" size={16} />
              </button>
              <span>
                {Math.floor(offset / pageSize) + 1} / {Math.ceil(total / pageSize)}
              </span>
              <button
                type="button"
                className="cv-icon"
                disabled={loading || offset + pageSize >= total}
                aria-label="下一页"
                onClick={() => changeQuery({ offset: offset + pageSize })}
              >
                <Icon name="forward" size={16} />
              </button>
            </nav>
          )}
          {matches && (
            <button
              type="button"
              className="cv-link"
              onClick={() => {
                changeQuery({ text: '', date: undefined, role: undefined, files: undefined, tag: undefined });
                setView('all');
              }}
            >
              <Icon name="back" size={14} /> 返回全部会话
            </button>
          )}
          {job && (
            <button
              type="button"
              className="cv-link cv-import-status"
              onClick={() => {
                setShowReport(true);
                setImportOpen(true);
              }}
            >
              <Icon name="restore" size={16} />{' '}
              {job.stage === 'ready' ? '待绑定资料' : job.stage === 'running' ? '正在导入' : '最近导入'}
            </button>
          )}
        </footer>
      </aside>

      <main className="cv-main" aria-busy={reading || undefined}>
        <div className="cv-main-tools">
          <nav aria-label="在本页结果中定位" className="cv-pagination">
            {matches && items.length > 0 && (
              <>
                <button
                  type="button"
                  className="cv-icon"
                  aria-label="上一条"
                  disabled={reading || selectedIndex <= 0}
                  onClick={() => {
                    void chooseConversation(items[selectedIndex - 1]);
                  }}
                >
                  <Icon name="back" size={16} />
                </button>
                <span>
                  {selectedIndex >= 0 ? offset + selectedIndex + 1 : '–'} / {total}
                </span>
                <button
                  type="button"
                  className="cv-icon"
                  aria-label="下一条"
                  disabled={reading || selectedIndex + 1 >= items.length}
                  onClick={() => {
                    void chooseConversation(items[selectedIndex + 1]);
                  }}
                >
                  <Icon name="forward" size={16} />
                </button>
              </>
            )}
          </nav>
          <button type="button" className="cv-icon" aria-label="关闭会话库" title="返回网页" onClick={onClose}>
            <Icon name="close" />
          </button>
        </div>
        {error && !importOpen && (
          <div className="cv-error" role="alert">
            {error}
            <button type="button" className="cv-icon" aria-label="关闭消息" onClick={() => setError('')}>
              <Icon name="close" size={16} />
            </button>
          </div>
        )}
        {reading && (
          <p className="cv-load-message" role="status">
            正在打开本地会话…
          </p>
        )}
        {selection && !reading ? (
          <Reader
            key={JSON.stringify([selection.conversation.workspace, selection.conversation.id])}
            conversation={selection.conversation}
            profileName={profileName}
            selectedLeaf={selection.leaf}
            match={selection.match}
            term={term}
            reportAvailable={Boolean(selection.conversation.batch)}
            onLocate={(leaf, node) => setSelection((current) => current && { ...current, leaf, match: node })}
            onPreview={(file) => {
              void showContent(file);
            }}
            onTags={saveTags}
            onOpen={() => {
              void openOriginal();
            }}
            onShowReport={() => {
              void showContent();
            }}
          />
        ) : (
          !reading && (
            <div className="cv-empty-reader">
              <Icon name="chat" size={28} />
              <h2>{total || matches || listError || loading ? '选择一条会话' : '还没有本地会话'}</h2>
              {total || matches || listError || loading ? (
                <p>从左侧打开会话，或搜索标题与消息。</p>
              ) : (
                <>
                  <p>选择官方导出的 ZIP 或 JSON 文件。</p>
                  <button
                    type="button"
                    className="cv-primary"
                    onClick={() => {
                      setError('');
                      setShowReport(false);
                      setImportOpen(true);
                    }}
                  >
                    导入记录
                  </button>
                </>
              )}
            </div>
          )
        )}
      </main>

      {importOpen && (
        <ImportDialog
          profileColor={profileColor}
          guide={(op) => void importAction({ op })}
          job={!showReport && (job?.stage === 'done' || job?.stage === 'cancelled') ? undefined : job}
          busy={busy}
          profileName={profileName}
          error={error}
          choose={() => {
            void importAction({ op: 'choose' });
          }}
          start={(token) => {
            void importAction({ op: 'import', token, confirmed: true });
          }}
          control={(op) => {
            void importAction({ op });
          }}
          onClose={() => {
            setImportOpen(false);
            setError('');
          }}
        />
      )}
      {dialog && (
        <Modal title={dialog.kind === 'preview' ? dialog.file.name : '导入报告'} onClose={closeDialog}>
          <div className="cv-modal-content">
            {dialog.error ? (
              <p role="alert">{dialog.error}</p>
            ) : useReport ? (
              <dl className="cv-import-stats">
                <div>
                  <dt>源文件</dt>
                  <dd>{useReport.name}</dd>
                </div>
                <div>
                  <dt>已导入</dt>
                  <dd>{useReport.added}</dd>
                </div>
                <div>
                  <dt>已跳过</dt>
                  <dd>{useReport.skipped}</dd>
                </div>
                <div>
                  <dt>解析失败</dt>
                  <dd>{useReport.failed}</dd>
                </div>
                <div>
                  <dt>不可用的附件</dt>
                  <dd>{useReport.missing}</dd>
                </div>
              </dl>
            ) : safeImage ? (
              <img
                className="cv-preview-image"
                alt={dialog.kind === 'preview' ? dialog.file.name : ''}
                src={safeImage}
              />
            ) : preview?.text !== undefined ? (
              <pre className="cv-preview-text">{preview.text}</pre>
            ) : preview ? (
              <p>此文件格式无法安全预览。</p>
            ) : (
              <p role="status">正在读取…</p>
            )}
            {useReport && useReport.errors.length > 0 && (
              <details className="cv-recovery">
                <summary>查看问题明细</summary>
                <ul>
                  {useReport.errors.map((issue, index) => (
                    <li key={index}>{issue}</li>
                  ))}
                </ul>
              </details>
            )}
          </div>
        </Modal>
      )}
    </section>
  );
}
