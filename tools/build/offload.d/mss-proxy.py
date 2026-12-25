"""ssh ProxyCommand for joined hosts: a TCP connection with segments small enough for their path.

Packets over about 1420 bytes from this machine to a joined host can get lost with no ICMP back, so ssh stalls at key
exchange.
"""

import os
import socket
import sys
import threading

MAX_SEGMENT = 1360


def main():
    host, port = sys.argv[1], int(sys.argv[2])
    connection = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    connection.setsockopt(socket.IPPROTO_TCP, socket.TCP_MAXSEG, MAX_SEGMENT)
    connection.settimeout(float(sys.argv[3]) if len(sys.argv) > 3 else None)
    connection.connect((host, port))
    connection.settimeout(None)

    def upload():
        while data := os.read(0, 65536):
            connection.sendall(data)
        connection.shutdown(socket.SHUT_WR)

    threading.Thread(target=upload, daemon=True).start()
    while data := connection.recv(65536):
        os.write(1, data)


if __name__ == "__main__":
    main()
