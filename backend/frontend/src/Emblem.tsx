/* 院徽原图是「徽章 + 字标」竖版锁形（827×1082）。这里只取上方徽章部分：
   容器裁切，图片按 827/700 放大并左移 63/700，使徽章正好填满方形容器。 */
export default function Emblem({ size, className = "" }: { size: number; className?: string }) {
  return <span className={`emblem ${className}`} style={{ width: size, height: size }} aria-hidden="true">
    <img src="/college-emblem.png" alt="" />
  </span>;
}
