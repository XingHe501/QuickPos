#!/usr/bin/env python3
"""QuickPOS .qsb 备份文件解析工具（支持 QuickPOS/1 及历史 QingSao/* 格式）

# 1. 查看版本签名、SHA-256 校验结果和各表行数
python inspect_qsb.py default.qsb

# 2. 直接打印某张表的前 20 条记录（如 products / orders / barcode_cache / settings）
python inspect_qsb.py default.qsb -t products -n 20

# 3. 导出为 JSON 用 VS Code 搜索查看
python inspect_qsb.py default.qsb --json dump.json

# 4. 导出为 SQLite 数据库，用 DB Browser / DataGrip 执行 SQL 查询
python inspect_qsb.py default.qsb --sqlite dump.db
"""
import argparse
import hashlib
import json
import sqlite3
import struct
from pathlib import Path


def decode_mutf8(raw: bytes) -> str:
    try:
        if b"\xc0\x80" not in raw:
            return raw.decode("utf-8")
    except UnicodeDecodeError:
        pass
    units = []
    i, n = 0, len(raw)
    while i < n:
        b = raw[i]
        if b < 0x80:
            units.append(b)
            i += 1
        elif (b & 0xE0) == 0xC0:
            units.append(((b & 0x1F) << 6) | (raw[i + 1] & 0x3F))
            i += 2
        else:
            units.append(((b & 0x0F) << 12) | ((raw[i + 1] & 0x3F) << 6) | (raw[i + 2] & 0x3F))
            i += 3
    return bytes(byte for u in units for byte in (u & 0xFF, (u >> 8) & 0xFF)).decode("utf-16-le")


def parse_qsb(path: Path) -> dict:
    data = path.read_bytes()
    if len(data) < 35:
        raise ValueError("文件过短，不是有效的 .qsb 备份")

    payload, tail_sha = data[:-32], data[-32:]
    calc_sha = hashlib.sha256(payload).digest()
    sha_ok = calc_sha == tail_sha

    pos = 0
    end = len(payload)

    def read_exact(n: int) -> bytes:
        nonlocal pos
        if pos + n > end:
            raise ValueError(f"文件截断（偏移 {pos}，需要 {n} 字节）")
        chunk = payload[pos : pos + n]
        pos += n
        return chunk

    def read_utf() -> str:
        length = struct.unpack(">H", read_exact(2))[0]
        return decode_mutf8(read_exact(length))

    signature = read_utf()
    tables = {}

    while pos < end:
        table_name = read_utf()
        columns = [c for c in read_utf().split(",") if c]
        rows = []
        while read_exact(1)[0] != 0:
            row = {}
            for col in columns:
                kind = read_exact(1)[0]
                if kind == 0:
                    row[col] = None
                elif kind == 1:
                    row[col] = struct.unpack(">q", read_exact(8))[0]
                elif kind == 2:
                    row[col] = read_utf()
                else:
                    raise ValueError(f"未知字段类型 {kind}（表 {table_name} 列 {col}）")
            rows.append(row)
        tables[table_name] = {"columns": columns, "rows": rows}

    return {
        "signature": signature,
        "sha256_valid": sha_ok,
        "sha256": tail_sha.hex(),
        "tables": tables,
    }


def export_sqlite(parsed: dict, db_path: Path) -> None:
    if db_path.exists():
        db_path.unlink()
    conn = sqlite3.connect(str(db_path))
    try:
        cur = conn.cursor()
        for name, info in parsed["tables"].items():
            cols = info["columns"]
            col_defs = ", ".join(f'"{c}"' for c in cols)
            cur.execute(f'CREATE TABLE "{name}" ({col_defs})')
            if info["rows"]:
                placeholders = ", ".join("?" for _ in cols)
                cur.executemany(
                    f'INSERT INTO "{name}" VALUES ({placeholders})',
                    [[r[c] for c in cols] for r in info["rows"]],
                )
        conn.commit()
    finally:
        conn.close()


def main() -> None:
    ap = argparse.ArgumentParser(description="查看/导出 QuickPOS .qsb 备份文件")
    ap.add_argument("qsb", type=Path, help=".qsb 文件路径")
    ap.add_argument("-t", "--table", help="打印指定表的内容")
    ap.add_argument("-n", "--limit", type=int, default=20, help="查看单表时最多显示行数（默认 20，0 表示全部）")
    ap.add_argument("--json", type=Path, help="导出为 JSON 文件")
    ap.add_argument("--sqlite", type=Path, help="导出为 SQLite .db 文件")
    args = ap.parse_args()

    parsed = parse_qsb(args.qsb)
    print(f"签名: {parsed['signature']}")
    print(f"SHA-256: {parsed['sha256']} ({'校验通过' if parsed['sha256_valid'] else '校验失败!'})")
    print("包含表及行数:")
    for name, info in parsed["tables"].items():
        print(f"  - {name:18s} {len(info['rows']):>6d} 行  ({', '.join(info['columns'])})")

    if args.table:
        info = parsed["tables"].get(args.table)
        if not info:
            raise SystemExit(f"未找到表: {args.table}")
        rows = info["rows"] if args.limit <= 0 else info["rows"][: args.limit]
        print(f"\n--- {args.table} (显示 {len(rows)}/{len(info['rows'])} 行) ---")
        print(json.dumps(rows, ensure_ascii=False, indent=2))

    if args.json:
        out = {
            "signature": parsed["signature"],
            "sha256_valid": parsed["sha256_valid"],
            "sha256": parsed["sha256"],
            "tables": {k: v["rows"] for k, v in parsed["tables"].items()},
        }
        args.json.write_text(json.dumps(out, ensure_ascii=False, indent=2), encoding="utf-8")
        print(f"\n已导出 JSON: {args.json}")

    if args.sqlite:
        export_sqlite(parsed, args.sqlite)
        print(f"已导出 SQLite: {args.sqlite}")


if __name__ == "__main__":
    main()