"""Pure-Python mysql.connector compatibility shim backed by PyMySQL.

Avoids bundling mysql-connector-python's native C extension on Android while
supporting the connection, buffered/dictionary cursor, and exception surface
used by mod-llm-chatter.
"""
from __future__ import annotations

from typing import Any

import pymysql
import pymysql.cursors
import pymysql.err

from . import errorcode  # noqa: F401


class Error(Exception):
    """Base error matching mysql.connector.Error (exposes .errno and .msg)."""

    def __init__(self, msg: str = "", errno: int | None = None):
        self.errno = errno
        self.msg = msg
        super().__init__(f"{errno}: {msg}" if errno is not None else msg)


class InterfaceError(Error):
    pass


class DatabaseError(Error):
    pass


class OperationalError(DatabaseError):
    pass


class ProgrammingError(DatabaseError):
    pass


class IntegrityError(DatabaseError):
    pass


def _wrap_error(exc: Exception) -> Error:
    errno = None
    msg = str(exc)
    if isinstance(exc, pymysql.err.MySQLError) and exc.args:
        if isinstance(exc.args[0], int):
            errno = exc.args[0]
            msg = str(exc.args[1]) if len(exc.args) > 1 else msg
    if isinstance(exc, pymysql.err.IntegrityError):
        return IntegrityError(msg, errno)
    if isinstance(exc, pymysql.err.ProgrammingError):
        return ProgrammingError(msg, errno)
    if isinstance(exc, pymysql.err.OperationalError):
        return OperationalError(msg, errno)
    if isinstance(exc, pymysql.err.InterfaceError):
        return InterfaceError(msg, errno)
    if isinstance(exc, pymysql.err.DatabaseError):
        return DatabaseError(msg, errno)
    return Error(msg, errno)


class _CursorWrapper:
    def __init__(self, raw_cursor: Any):
        self._cursor = raw_cursor

    def execute(self, operation: str, params: Any = None, multi: bool = False):
        try:
            if params is None:
                return self._cursor.execute(operation)
            return self._cursor.execute(operation, params)
        except pymysql.err.MySQLError as exc:
            raise _wrap_error(exc) from exc

    def executemany(self, operation: str, seq_params: Any):
        try:
            return self._cursor.executemany(operation, seq_params)
        except pymysql.err.MySQLError as exc:
            raise _wrap_error(exc) from exc

    def fetchone(self):
        try:
            return self._cursor.fetchone()
        except pymysql.err.MySQLError as exc:
            raise _wrap_error(exc) from exc

    def fetchmany(self, size: int | None = None):
        try:
            return self._cursor.fetchmany(size)
        except pymysql.err.MySQLError as exc:
            raise _wrap_error(exc) from exc

    def fetchall(self):
        try:
            return self._cursor.fetchall()
        except pymysql.err.MySQLError as exc:
            raise _wrap_error(exc) from exc

    def close(self) -> None:
        self._cursor.close()

    @property
    def rowcount(self) -> int:
        return self._cursor.rowcount

    @property
    def lastrowid(self) -> int | None:
        return self._cursor.lastrowid

    @property
    def description(self):
        return self._cursor.description

    def __iter__(self):
        return iter(self._cursor)

    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc, tb):
        self.close()
        return False


class _ConnectionWrapper:
    def __init__(self, raw_conn: pymysql.connections.Connection):
        self._conn = raw_conn

    def cursor(self, buffered: bool | None = None, dictionary: bool = False, **kwargs):
        cursor_cls = pymysql.cursors.DictCursor if dictionary else pymysql.cursors.Cursor
        return _CursorWrapper(self._conn.cursor(cursor_cls))

    def commit(self) -> None:
        try:
            self._conn.commit()
        except pymysql.err.MySQLError as exc:
            raise _wrap_error(exc) from exc

    def rollback(self) -> None:
        try:
            self._conn.rollback()
        except pymysql.err.MySQLError as exc:
            raise _wrap_error(exc) from exc

    def close(self) -> None:
        try:
            self._conn.close()
        except pymysql.err.MySQLError:
            pass

    def is_connected(self) -> bool:
        return bool(getattr(self._conn, "open", False))

    def ping(self, reconnect: bool = False, attempts: int = 1, delay: int = 0) -> None:
        try:
            self._conn.ping(reconnect=reconnect)
        except pymysql.err.MySQLError as exc:
            raise _wrap_error(exc) from exc

    def reconnect(self, attempts: int = 1, delay: int = 0) -> None:
        self.ping(reconnect=True, attempts=attempts, delay=delay)

    @property
    def autocommit(self) -> bool:
        return bool(self._conn.get_autocommit())

    @autocommit.setter
    def autocommit(self, value: bool) -> None:
        self._conn.autocommit(bool(value))

    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc, tb):
        self.close()
        return False


def connect(
    host: str = "127.0.0.1",
    port: int = 3306,
    user: str = "",
    password: str = "",
    database: str | None = None,
    buffered: bool = True,
    autocommit: bool = False,
    connection_timeout: int = 10,
    unix_socket: str | None = None,
    charset: str = "utf8mb4",
    **kwargs,
) -> _ConnectionWrapper:
    del buffered, kwargs
    target_host = "127.0.0.1" if host in ("", "localhost") and not unix_socket else host
    try:
        conn = pymysql.connect(
            host=target_host,
            port=int(port),
            user=user,
            password=password,
            database=database,
            autocommit=autocommit,
            connect_timeout=int(connection_timeout),
            unix_socket=unix_socket,
            charset=charset,
        )
        return _ConnectionWrapper(conn)
    except Exception as exc:
        raise _wrap_error(exc) from exc
