// 注释：移动端与桌面端兼容的剪贴板复制工具函数
// 时间：2026/11/29
// 作者：郭翰林

/**
 * 注释：通过隐藏 textarea + execCommand('copy') 兜底复制（兼容 HTTP 内网地址及 iOS/Android 浏览器）
 */
function fallbackCopyByTextarea(text: string): boolean {
  if (typeof document === 'undefined') {
    return false;
  }

  const textarea = document.createElement('textarea');
  textarea.value = text;
  textarea.setAttribute('readonly', '');
  textarea.setAttribute('aria-hidden', 'true');
  textarea.style.position = 'fixed';
  textarea.style.top = '0';
  textarea.style.left = '0';
  textarea.style.width = '2em';
  textarea.style.height = '2em';
  textarea.style.padding = '0';
  textarea.style.border = 'none';
  textarea.style.outline = 'none';
  textarea.style.boxShadow = 'none';
  textarea.style.background = 'transparent';
  textarea.style.opacity = '0';
  // 注释：16px 字体可避免 iOS Safari 聚焦输入元素时触发页面自动放大
  textarea.style.fontSize = '16px';

  const activeElement = document.activeElement as HTMLElement | null;
  const selection = typeof window !== 'undefined' ? window.getSelection() : null;
  const savedRanges: Range[] = [];
  if (selection && selection.rangeCount > 0) {
    for (let i = 0; i < selection.rangeCount; i++) {
      savedRanges.push(selection.getRangeAt(i));
    }
  }

  document.body.appendChild(textarea);

  let copied = false;
  try {
    textarea.focus({ preventScroll: true });
    textarea.select();
    textarea.setSelectionRange(0, text.length);

    if (selection) {
      const range = document.createRange();
      range.selectNodeContents(textarea);
      selection.removeAllRanges();
      selection.addRange(range);
      textarea.setSelectionRange(0, text.length);
    }

    copied = document.execCommand('copy');
  } catch {
    copied = false;
  } finally {
    document.body.removeChild(textarea);
    if (selection) {
      selection.removeAllRanges();
      for (const range of savedRanges) {
        selection.addRange(range);
      }
    }
    if (activeElement && typeof activeElement.focus === 'function') {
      activeElement.focus({ preventScroll: true });
    }
  }

  return copied;
}

/**
 * 注释：复制文本到系统剪贴板（优先 Clipboard API，失败后自动降级为 textarea 兼容复制）
 */
export async function copyTextToClipboard(text: string): Promise<boolean> {
  if (!text || typeof window === 'undefined') {
    return false;
  }

  if (
    window.isSecureContext &&
    typeof navigator !== 'undefined' &&
    navigator.clipboard &&
    typeof navigator.clipboard.writeText === 'function'
  ) {
    try {
      await navigator.clipboard.writeText(text);
      return true;
    } catch {
      // 注释：部分移动端浏览器或 WebView 会拒绝异步 Clipboard API，降级走同步选区复制
    }
  }

  return fallbackCopyByTextarea(text);
}

/**
 * 注释：高亮选中指定 DOM 容器内的全部文本，方便极端环境下用户直接长按系统拷贝
 */
export function selectElementText(element: HTMLElement | null): boolean {
  if (!element || typeof window === 'undefined' || typeof document === 'undefined') {
    return false;
  }

  const selection = window.getSelection();
  if (!selection) {
    return false;
  }

  try {
    const range = document.createRange();
    range.selectNodeContents(element);
    selection.removeAllRanges();
    selection.addRange(range);
    return true;
  } catch {
    return false;
  }
}
