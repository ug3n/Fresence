#!/usr/bin/env python3
# HTTP CONNECT relay to the dev server for clients that cannot see 10.0.2.2: tools/run/desktop and a phone behind adb reverse.
# Also forwards 10.0.2.2:18082 to the pick inbox listener (reports from dev builds).
# Usage: connect-relay.py <listen port> <server port>
import asyncio
import sys

REPORT_PORT = 18082


async def pipe(reader, writer):
    try:
        while data := await reader.read(65536):
            writer.write(data)
            await writer.drain()
    finally:
        writer.close()


async def handle(reader, writer):
    upstream = None
    try:
        header = await reader.readuntil(b"\r\n\r\n")
        method, target, _ = header.split(b"\r\n", 1)[0].split()
        server_port = int(sys.argv[2])
        ports = {f"10.0.2.2:{server_port}".encode(): server_port, f"10.0.2.2:{REPORT_PORT}".encode(): REPORT_PORT}
        if method != b"CONNECT" or target not in ports:
            print(f"relay_request_refused method={method.decode(errors='replace')} target={target.decode(errors='replace')}", flush=True)
            writer.write(b"HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n")
            await writer.drain()
            return
        remote, upstream = await asyncio.open_connection("127.0.0.1", ports[target])
        writer.write(b"HTTP/1.1 200 Connection established\r\n\r\n")
        await writer.drain()
        await asyncio.gather(pipe(reader, upstream), pipe(remote, writer))
    except (OSError, ValueError, asyncio.IncompleteReadError, asyncio.LimitOverrunError) as error:
        print(f"relay_connect_failed error={error!r}", flush=True)
    finally:
        writer.close()
        if upstream is not None:
            upstream.close()


async def main():
    server = await asyncio.start_server(handle, "127.0.0.1", int(sys.argv[1]))
    async with server:
        await server.serve_forever()


asyncio.run(main())
