#!/usr/bin/env bash
# 教务系统 URL 前缀的只读回归（问题 1 的复现 / 验收脚本）。
#
# 实测结论（2026-10-16，真实站点，仅 GET、不提交任何表单）：
#   GET http://jw.example.invalid/cdjy/cdjy_cxKxcdlb.html         -> 404，正文 "Sorry, Page Not Found"
#   GET http://jw.example.invalid/jwglxt/cdjy/cdjy_cxKxcdlb.html  -> 302 -> /jwglxt/xtgl/login_slogin.html
# 断言：**带 /jwglxt 的不能出现 404 / Not Found**（302 或 200 都算对）。
#
# 用法：
#   tools/verify-jw-url-prefix.sh
#   JW_BASE=http://other-host tools/verify-jw-url-prefix.sh
set -uo pipefail

BASE="${JW_BASE:-http://jw.example.invalid}"
PATHS=(
  "/cdjy/cdjy_cxKxcdlb.html"
  "/kbcx/xskbcx_cxXskbcxIndex.html"
  "/cjcx/cjcx_cxDgXscj.html"
  "/kwgl/kscx_cxXsksxxIndex.html"
  "/xsxxxggl/xsgrxxwh_cxXsgrxx.html"
)

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

fail=0
printf "base = %s\n\n" "$BASE"
printf "%-44s %-28s %-8s %s\n" "路径" "带 /jwglxt" "裸路径" "结果"
for p in "${PATHS[@]}"; do
  # 带前缀（正确写法）
  out1=$(curl -s -m 25 -o "$TMP/b1" -w "%{http_code}|%{redirect_url}" "$BASE/jwglxt$p") || out1="ERR|"
  # 裸路径（用户报的 404 那种写法）
  out2=$(curl -s -m 25 -o "$TMP/b2" -w "%{http_code}|%{redirect_url}" "$BASE$p") || out2="ERR|"
  code1="${out1%%|*}"; redir1="${out1#*|}"
  code2="${out2%%|*}"
  body1=$(tr -d "\000" < "$TMP/b1" 2>/dev/null | head -c 4000)

  verdict="PASS"
  if [[ "$code1" == "ERR" ]]; then
    verdict="ERROR(网络不通)"
  elif [[ ! "$code1" =~ ^[23] ]]; then
    verdict="FAIL(HTTP $code1)"
  elif printf "%s" "$body1" | grep -qi "Page Not Found"; then
    verdict="FAIL(正文 Not Found)"
  fi
  [[ "$verdict" == "PASS" ]] || fail=1

  where="$code1"
  [[ -n "$redir1" ]] && where="$code1 -> $redir1"
  printf "%-44s %-28s %-8s %s\n" "$p" "$where" "$code2" "$verdict"
  if [[ "$verdict" != "PASS" ]]; then
    printf "   带前缀正文开头：%s\n" "$(printf "%s" "$body1" | tr "\n" " " | head -c 160)"
  fi
done

echo
if [[ "$fail" -eq 0 ]]; then
  echo "全部通过：带 /jwglxt 的路径都没有 Not Found（302/200 都算对）。"
else
  echo "有失败：带 /jwglxt 的路径仍出现 404 / Not Found 或网络错误。"
fi
exit "$fail"
