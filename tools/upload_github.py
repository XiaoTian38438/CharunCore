#!/usr/bin/env python3
"""
把本地 git HEAD 的完整树上传到 GitHub（走 REST API，不依赖 git push）。

背景：本机到 github.com 的 git 通道被代理拦截（CONNECT 502），但 api.github.com 可用。
所以用 Git Data API 逐文件上传 blob → 建 tree → 建 commit → 更新 ref。

用法:
  python tools/upload_github.py                    # 上传 HEAD 到默认分支
  python tools/upload_github.py --release 26.12.10 # 顺带建 tag + release 并上传 dist zip
"""
import base64
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

API = "https://api.github.com"
UPLOADS = "https://uploads.github.com"


def run(cmd, **kw):
    return subprocess.check_output(cmd, text=True, **kw).strip()


def token():
    t = os.environ.get("GITHUB_TOKEN") or os.environ.get("GH_TOKEN")
    if t:
        return t
    try:
        out = run(["git", "credential", "fill"],
                  input="protocol=https\nhost=github.com\n\n")
        for line in out.splitlines():
            if line.startswith("password="):
                return line.split("=", 1)[1]
    except Exception:
        pass
    sys.exit("找不到 GitHub token（设置 GITHUB_TOKEN 或先 git push 一次缓存凭据）")


TOKEN = token()


def api(method, url, payload=None, raw=None, ctype="application/json", timeout=180):
    data = raw
    if payload is not None:
        data = json.dumps(payload).encode()
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Authorization", "Bearer " + TOKEN)
    req.add_header("Accept", "application/vnd.github+json")
    req.add_header("User-Agent", "CharunCore-uploader")
    if data is not None:
        req.add_header("Content-Type", ctype)
    for attempt in range(4):
        try:
            with urllib.request.urlopen(req, timeout=timeout) as r:
                body = r.read()
                return json.loads(body) if body else {}
        except urllib.error.HTTPError as e:
            msg = e.read().decode("utf-8", "replace")[:500]
            if e.code in (500, 502, 503, 504) and attempt < 3:
                time.sleep(2 * (attempt + 1))
                continue
            raise SystemExit(f"HTTP {e.code} {method} {url}\n{msg}")
        except Exception as e:
            if attempt < 3:
                time.sleep(2 * (attempt + 1))
                continue
            raise


def owner_repo():
    url = run(["git", "remote", "get-url", "origin"])
    if url.endswith(".git"):
        url = url[:-4]
    if "github.com" not in url:
        sys.exit("origin 不是 GitHub 仓库: " + url)
    tail = url.split("github.com", 1)[1].lstrip(":/")
    owner, repo = tail.split("/")[:2]
    return owner, repo


def main():
    owner, repo = owner_repo()
    branch = "main/1.21.11"
    for a in sys.argv[1:]:
        if a.startswith("--branch="):
            branch = a.split("=", 1)[1]
    release_tag = None
    for i, a in enumerate(sys.argv):
        if a == "--release":
            release_tag = sys.argv[i + 1]

    encoded_branch = urllib.parse.quote(branch, safe="")
    remote_ref = api("GET", f"{API}/repos/{owner}/{repo}/git/ref/heads/{encoded_branch}")
    remote_sha = remote_ref["object"]["sha"]
    remote_commit = api("GET", f"{API}/repos/{owner}/{repo}/git/commits/{remote_sha}")
    base_tree = remote_commit["tree"]["sha"]
    print(f"远端 {branch} = {remote_sha[:10]}  tree={base_tree[:10]}")

    local_sha = run(["git", "rev-parse", "HEAD"])
    print(f"本地 HEAD = {local_sha[:10]}")

    def tree_of(rev):
        # 用本地 git 读（远端提交在本地都有）
        out = run(["git", "ls-tree", "-r", "-z", rev])
        m = {}
        for rec in out.split("\0"):
            if not rec:
                continue
            meta, path = rec.split("\t", 1)
            mode, typ, sha = meta.split()
            if typ == "blob":
                m[path] = (mode, sha)
        return m

    local = tree_of(local_sha)
    # 远端提交可能是"服务端造的"（本脚本上传时生成），本地 git 里没有 →
    # 必须走 API 递归列树，否则会把 1200+ 个文件全部当成"新增"重传。
    has_local = subprocess.run(["git", "cat-file", "-e", remote_sha + "^{commit}"]).returncode == 0
    if has_local:
        try:
            remote = tree_of(remote_sha)
        except subprocess.CalledProcessError:
            remote = {}
    else:
        remote = {}
        page = api("GET", f"{API}/repos/{owner}/{repo}/git/trees/{base_tree}?recursive=1")
        for e in page.get("tree", []):
            if e.get("type") == "blob":
                remote[e["path"]] = (e.get("mode", "100644"), e["sha"])
    print(f"文件: 本地 {len(local)}  远端 {len(remote)}")

    changed = [p for p, v in local.items() if remote.get(p) != v]
    deleted = [p for p in remote if p not in local]
    print(f"需上传 {len(changed)} 个、删除 {len(deleted)} 个")

    entries = []
    done = 0
    for path in changed:
        mode, blob_sha = local[path]
        # 必须取 **git blob** 的内容，而不是工作区文件：
        # 工作区可能是 CRLF（core.autocrlf），直接上传会让远端 tree 与本地 tree 不一致，
        # 而且每次都会被判定为"有变更"而重传。
        content = subprocess.check_output(["git", "cat-file", "blob", blob_sha])
        blob = api("POST", f"{API}/repos/{owner}/{repo}/git/blobs",
                   {"content": base64.b64encode(content).decode(), "encoding": "base64"})
        entries.append({"path": path, "mode": mode, "type": "blob", "sha": blob["sha"]})
        done += 1
        if done % 25 == 0 or done == len(changed):
            print(f"  已上传 {done}/{len(changed)}")
    for path in deleted:
        entries.append({"path": path, "mode": "100644", "type": "blob", "sha": None})

    if not entries:
        print("没有差异，无需提交。")
        new_commit = remote_sha
    else:
        tree = api("POST", f"{API}/repos/{owner}/{repo}/git/trees",
                   {"base_tree": base_tree, "tree": entries})
        msg = run(["git", "log", "-1", "--pretty=%B", local_sha])
        commit = api("POST", f"{API}/repos/{owner}/{repo}/git/commits",
                     {"message": msg, "tree": tree["sha"], "parents": [remote_sha]})
        new_commit = commit["sha"]
        api("PATCH", f"{API}/repos/{owner}/{repo}/git/refs/heads/{encoded_branch}",
            {"sha": new_commit, "force": False})
        print(f"已提交 {new_commit[:10]} → {branch}")

    if release_tag:
        make_release(owner, repo, release_tag, new_commit)


def make_release(owner, repo, tag, commit_sha):
    tag_ref = f"refs/tags/{tag}"
    try:
        api("POST", f"{API}/repos/{owner}/{repo}/git/refs",
            {"ref": tag_ref, "sha": commit_sha})
        print("已创建 tag " + tag)
    except SystemExit as e:
        print("tag 可能已存在：" + str(e)[:80])

    try:
        rel = api("GET", f"{API}/repos/{owner}/{repo}/releases/tags/{tag}")
        print("release 已存在，跳过创建")
    except SystemExit:
        rel = api("POST", f"{API}/repos/{owner}/{repo}/releases", {
            "tag_name": tag,
            "target_commitish": commit_sha,
            "name": "CharunCore " + tag.replace("launcher-", ""),
            "body": "自动构建的运行包（核心 jar + 运行依赖 + 原版数据）。\n"
                    "用 `CharunLauncher.jar` 启动会自动下载并校验 SHA-256。",
            "draft": False,
            "prerelease": False,
        })
        print("已创建 release " + tag)

    assets = api("GET", f"{API}/repos/{owner}/{repo}/releases/{rel['id']}/assets")
    name = "charuncore-dist.zip"
    for a in assets:
        if a["name"] == name:
            api("DELETE", f"{API}/repos/{owner}/{repo}/releases/assets/{a['id']}")
            print("删除旧资产 " + name)

    path = os.path.join("dist", name)
    size = os.path.getsize(path)
    print(f"上传资产 {name} ({size/1048576:.1f} MB) …")
    url = (f"{UPLOADS}/repos/{owner}/{repo}/releases/{rel['id']}/assets"
           f"?name={urllib.parse.quote(name)}")
    with open(path, "rb") as f:
        data = f.read()
    api("POST", url, raw=data, ctype="application/zip", timeout=3600)
    print("资产上传完成")


if __name__ == "__main__":
    main()
