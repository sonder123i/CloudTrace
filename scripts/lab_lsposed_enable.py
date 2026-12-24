"""在电脑上修改 LSPosed 的模块数据库：启用指定模块并写入作用域。

用法：
  python lab_lsposed_enable.py --db modules_config.db --apk /data/app/.../base.apk \
      --module com.zcshou.gogogo.lab \
      --scope com.zjwh.android_wh_physicalfitness,com.lptiyu.tanke

只改 modules / modules_state / scope 三张表，其余数据原样保留。
"""
import argparse
import sqlite3


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--db', required=True)
    ap.add_argument('--module', default='com.zcshou.gogogo.lab')
    ap.add_argument('--apk', required=True)
    ap.add_argument('--scope', required=True)
    args = ap.parse_args()

    scopes = [s.strip() for s in args.scope.split(',') if s.strip()]
    con = sqlite3.connect(args.db)
    cur = con.cursor()
    cur.execute('select 1 from modules where module_pkg_name=?', (args.module,))
    if not cur.fetchone():
        cur.execute(
            'insert into modules(module_pkg_name, apk_path) values(?,?)',
            (args.module, args.apk),
        )
    cur.execute(
        'insert into modules_state(module_pkg_name, user_id, enabled, scope_request_blocked) '
        'values(?,0,1,0) '
        'on conflict(module_pkg_name, user_id) do update set enabled=1',
        (args.module,),
    )
    for pkg in scopes:
        cur.execute(
            'insert or ignore into scope(module_pkg_name, app_pkg_name, user_id) '
            'values(?,?,0)',
            (args.module, pkg),
        )
    con.commit()

    enabled = cur.execute(
        'select enabled from modules_state where module_pkg_name=? and user_id=0',
        (args.module,),
    ).fetchone()
    got = [r[0] for r in cur.execute(
        'select app_pkg_name from scope where module_pkg_name=? and user_id=0',
        (args.module,),
    ).fetchall()]
    con.close()
    print('module enabled=%s scope=%s' % (bool(enabled and enabled[0]), ','.join(sorted(got))))


if __name__ == '__main__':
    main()
