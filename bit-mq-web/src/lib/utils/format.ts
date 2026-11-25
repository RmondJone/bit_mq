// 注释：根据价格量级自适应格式化展示精度
// 时间：2026/11/25
// 作者：郭翰林
export function formatAdaptivePrice(value?: number | null): string {
  if (value === undefined || value === null || Number.isNaN(value) || value <= 0) {
    return '--';
  }
  const abs = Math.abs(value);
  if (abs >= 1000) return `$${value.toFixed(2)}`;
  if (abs >= 10) return `$${value.toFixed(3)}`;
  if (abs >= 1) return `$${value.toFixed(4)}`;
  if (abs >= 0.01) return `$${value.toFixed(5)}`;
  return `$${value.toFixed(8)}`;
}

// 注释：格式化 Date 为 yyyy-MM-dd HH:mm:ss
// 时间：2026/11/25
// 作者：郭翰林
export function formatLocalDateTime(d: Date): string {
  function pad(n: number): string {
    return n < 10 ? '0' + n : String(n);
  }
  const year = d.getFullYear();
  const month = pad(d.getMonth() + 1);
  const day = pad(d.getDate());
  const hours = pad(d.getHours());
  const minutes = pad(d.getMinutes());
  const seconds = pad(d.getSeconds());
  return `${year}-${month}-${day} ${hours}:${minutes}:${seconds}`;
}
