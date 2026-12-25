#include <dirent.h>
#include <fcntl.h>
#include <linux/input.h>
#include <stdio.h>
#include <string.h>
#include <sys/ioctl.h>
#include <unistd.h>

int main(int argc, char **argv) {
  const char *want = argc > 1 ? argv[1] : "touchscreen";
  DIR *dir = opendir("/dev/input");
  if (!dir) { perror("opendir /dev/input"); return 1; }
  struct dirent *e;
  while ((e = readdir(dir))) {
    if (strncmp(e->d_name, "event", 5)) continue;
    char path[64], name[128] = "";
    snprintf(path, sizeof path, "/dev/input/%s", e->d_name);
    int fd = open(path, O_RDONLY);
    if (fd < 0) continue;
    if (ioctl(fd, EVIOCGNAME(sizeof name), name) < 0 || !strstr(name, want)) { close(fd); continue; }
    if (ioctl(fd, EVIOCGRAB, 1) < 0) { perror("EVIOCGRAB"); return 1; }
    printf("grabbed %s (%s)\n", path, name);
    fflush(stdout);
    for (;;) pause();
  }
  fprintf(stderr, "no input device with \"%s\" in its name\n", want);
  return 1;
}
