/*
 * 精简 libintl 兼容层 —— 给把 gettext 挖空的 libc 补上翻译能力
 * 适用场景：proot/嵌入式 Linux 的 libc 里 dcgettext/dgettext 是空实现（符号在、返回原文），
 *          导致所有 C++ 程序（Qt/KDE）界面永远是英文，而 Python/QML 自带实现仍正常。
 *
 * 编译：
 *   x86_64 验证: gcc -shared -fPIC -O2 -Wno-format-truncation -o libintl-test.so libintl-shim.c
 *   arm64 交叉:  aarch64-linux-gnu-gcc -shared -fPIC -O2 -Wno-format-truncation -o libintl-arm64.so libintl-shim.c
 *
 * 部署：
 *   cp libintl-arm64.so /usr/local/lib/libintl.so.8
 *   ln -sf libintl.so.8 /usr/local/lib/libintl.so
 *   export LD_PRELOAD=/usr/local/lib/libintl.so.8      # 会话级，可回滚；不要写 /etc/ld.so.preload
 *
 * 验证（必须用 gettext 命令或直接开窗口，ctypes.CDLL 显式加载会绕过预加载）：
 *   LD_PRELOAD=./libintl-test.so LC_ALL=zh_CN.UTF-8 TEXTDOMAINDIR=/tmp/gt gettext -d dolphin "&View"
 */
#define _GNU_SOURCE
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <limits.h>
#include <locale.h>
#include <unistd.h>
#include <pthread.h>

#define MAX_CATALOGS 32
#define MAX_LOCALES 6

/* cn49 崩溃修复：plasmashell 等多线程程序会并发调 gettext，
   原来的实现没有任何锁 —— 两个线程同时初始化同一份 catalog，
   一个线程 free/malloc 另一个正在读 → double free / heap corruption。
   这里用一把静态锁 + 线程局部重入标记（重入时直接返回原文，宁可少翻译也不崩）。 */
static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static __thread int g_in_translate = 0;

struct mo_entry {
    const char *msgid;
    const char *msgstr;
    unsigned int msgid_len;
    unsigned int msgstr_len;
};

struct catalog {
    char path[PATH_MAX];
    char *data;
    size_t size;
    struct mo_entry *entries;
    unsigned int count;
    int loaded;
};

static char g_domain_dir[PATH_MAX] = "/usr/share/locale";
static char g_current_domain[256] = "messages";
static struct catalog g_catalogs[MAX_CATALOGS];
static int g_catalog_count = 0;

static unsigned int rd32(const unsigned char *p)
{
    return (unsigned int)p[0] | ((unsigned int)p[1] << 8) |
           ((unsigned int)p[2] << 16) | ((unsigned int)p[3] << 24);
}

/* 按 gettext 的优先顺序展开候选 locale 名 */
static int locale_candidates(char out[][64], int max)
{
    const char *v;
    char buf[128];
    int n = 0;

    v = getenv("LANGUAGE");
    if (v && *v) {
        const char *s = v;
        while (*s && n < max) {
            const char *e = strchr(s, ':');
            size_t len = e ? (size_t)(e - s) : strlen(s);
            if (len > 0 && len < 63) {
                memcpy(out[n], s, len);
                out[n][len] = 0;
                n++;
            }
            if (!e) break;
            s = e + 1;
        }
    }
    v = getenv("LC_ALL");
    if (!v || !*v) v = getenv("LC_MESSAGES");
    if (!v || !*v) v = getenv("LANG");
    if (v && *v) {
        snprintf(buf, sizeof buf, "%s", v);
        char *dot = strchr(buf, '.');
        char base[64];
        if (dot) snprintf(base, sizeof base, "%.*s", (int)(dot - buf), buf);
        else     snprintf(base, sizeof base, "%s", buf);
        if (n < max && buf[0]) { snprintf(out[n], 64, "%s", buf); n++; }
        if (dot && n < max) { snprintf(out[n], 64, "%s%s", base, dot + 1); n++; }
        if (n < max) { snprintf(out[n], 64, "%s", base); n++; }
        char *us = strchr(base, '_');
        if (us && n < max) { snprintf(out[n], 64, "%.*s", (int)(us - base), base); n++; }
    }
    return n;
}

/* .mo 格式：magic 0x950412de；off 8=条目数，12=原串表，16=译串表；每表每条 8 字节(len,pos) */
static int load_catalog(struct catalog *c)
{
    FILE *f;
    long sz;
    unsigned char *d;
    unsigned int nstrings, orig_off, trans_off, i;

    if (c->loaded) return c->entries != NULL;
    c->loaded = 1;

    f = fopen(c->path, "rb");
    if (!f) return 0;
    if (fseek(f, 0, SEEK_END) != 0) { fclose(f); return 0; }
    sz = ftell(f);
    if (sz <= 0 || sz > (long)(200 * 1024 * 1024)) { fclose(f); return 0; }
    rewind(f);
    d = (unsigned char *)malloc((size_t)sz);
    if (!d) { fclose(f); return 0; }
    if (fread(d, 1, (size_t)sz, f) != (size_t)sz) { free(d); fclose(f); return 0; }
    fclose(f);

    if (rd32(d) != 0x950412de) { free(d); return 0; }

    nstrings  = rd32(d + 8);
    orig_off  = rd32(d + 12);
    trans_off = rd32(d + 16);
    if (nstrings == 0 || orig_off + nstrings * 8 > (unsigned int)sz ||
        trans_off + nstrings * 8 > (unsigned int)sz) { free(d); return 0; }

    c->entries = (struct mo_entry *)calloc(nstrings, sizeof(struct mo_entry));
    if (!c->entries) { free(d); return 0; }

    for (i = 0; i < nstrings; i++) {
        unsigned int olen = rd32(d + orig_off + i * 8);
        unsigned int opos = rd32(d + orig_off + i * 8 + 4);
        unsigned int tlen = rd32(d + trans_off + i * 8);
        unsigned int tpos = rd32(d + trans_off + i * 8 + 4);
        if (opos + olen > (unsigned int)sz || tpos + tlen > (unsigned int)sz) continue;
        c->entries[i].msgid = (const char *)(d + opos);
        c->entries[i].msgid_len = olen;
        c->entries[i].msgstr = (const char *)(d + tpos);
        c->entries[i].msgstr_len = tlen;
    }
    c->data = (char *)d;
    c->size = (size_t)sz;
    c->count = nstrings;
    return 1;
}

static struct catalog *get_catalog(const char *domain)
{
    char locs[MAX_LOCALES][64];
    int nloc, i, j;
    struct catalog *c;

    if (!domain || !*domain) domain = g_current_domain;

    nloc = locale_candidates(locs, MAX_LOCALES);
    for (i = 0; i < nloc; i++) {
        char p[PATH_MAX];
        if (locs[i][0] == 'C' || locs[i][0] == 'P' || locs[i][0] == 'E' || locs[i][0] == 0) continue;
        snprintf(p, sizeof p, "%s/%s/LC_MESSAGES/%s.mo", g_domain_dir, locs[i], domain);
        if (access(p, R_OK) != 0) continue;

        for (j = 0; j < g_catalog_count; j++)
            if (strcmp(g_catalogs[j].path, p) == 0) return &g_catalogs[j];
        if (g_catalog_count >= MAX_CATALOGS) return NULL;
        c = &g_catalogs[g_catalog_count++];
        memset(c, 0, sizeof *c);
        snprintf(c->path, sizeof c->path, "%s", p);
        if (load_catalog(c)) return c;
        g_catalog_count--;
        return NULL;
    }
    return NULL;
}

static const char *do_translate_locked(const char *domain, const char *msgid)
{
    struct catalog *c;
    unsigned int i;

    if (!msgid || !*msgid) return msgid;
    c = get_catalog(domain);
    if (!c) return msgid;

    for (i = 0; i < c->count; i++) {
        if (c->entries[i].msgid_len != strlen(msgid)) continue;
        if (memcmp(c->entries[i].msgid, msgid, c->entries[i].msgid_len) != 0) continue;
        if (c->entries[i].msgstr_len == 0) return msgid;
        return c->entries[i].msgstr;
    }
    return msgid;
}

/* 加锁外壳：并发安全，禁止重入（重入时返回原文，不递归取锁） */
static const char *do_translate(const char *domain, const char *msgid)
{
    const char *res;

    if (!msgid || !*msgid) return msgid;
    if (g_in_translate) return msgid;
    g_in_translate = 1;
    pthread_mutex_lock(&g_lock);
    res = do_translate_locked(domain, msgid);
    pthread_mutex_unlock(&g_lock);
    g_in_translate = 0;
    return res;
}

/* ---- 导出给 libc 覆盖用的 gettext API ---- */
char *bindtextdomain(const char *domainname, const char *dirname)
{
    (void)domainname;
    if (dirname && *dirname) {
        pthread_mutex_lock(&g_lock);
        snprintf(g_domain_dir, sizeof g_domain_dir, "%s", dirname);
        g_catalog_count = 0;
        pthread_mutex_unlock(&g_lock);
    }
    return g_domain_dir;
}

char *bind_textdomain_codeset(const char *domainname, const char *codeset)
{
    (void)domainname;
    return (char *)(codeset ? codeset : "UTF-8");
}

char *textdomain(const char *domainname)
{
    if (domainname && *domainname) {
        pthread_mutex_lock(&g_lock);
        snprintf(g_current_domain, sizeof g_current_domain, "%s", domainname);
        pthread_mutex_unlock(&g_lock);
    }
    return g_current_domain;
}

char *gettext(const char *msgid)
{
    char dom[256];
    if (!msgid || !*msgid) return (char *)msgid;
    if (g_in_translate) return (char *)msgid;
    pthread_mutex_lock(&g_lock);                    /* 拷一份域名，避免并发写竞争 */
    snprintf(dom, sizeof dom, "%s", g_current_domain);
    pthread_mutex_unlock(&g_lock);
    return (char *)do_translate(dom, msgid);
}
char *dgettext(const char *domainname, const char *msgid) { return (char *)do_translate(domainname, msgid); }
char *dcgettext(const char *domainname, const char *msgid, int category)
{ (void)category; return (char *)do_translate(domainname, msgid); }

/* 复数形式简化为取单/复数原文（界面文字够用） */
char *ngettext(const char *msgid, const char *msgid_plural, unsigned long int n)
{ return (char *)(n == 1 ? do_translate(g_current_domain, msgid) : do_translate(g_current_domain, msgid_plural)); }
char *dngettext(const char *domainname, const char *msgid, const char *msgid_plural, unsigned long int n)
{ return (char *)(n == 1 ? do_translate(domainname, msgid) : do_translate(domainname, msgid_plural)); }
char *dcngettext(const char *domainname, const char *msgid, const char *msgid_plural, unsigned long int n, int c)
{ (void)c; return (char *)(n == 1 ? do_translate(domainname, msgid) : do_translate(domainname, msgid_plural)); }
