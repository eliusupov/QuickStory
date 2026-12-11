// MTS (ITC stage) window layout for HD. v84 0x5AED79.. creates the eight ITC windows
// with CWnd::CreateWnd (0xA26758) at fixed 800x600 positions, pushed as h, w, top, left.
// The stage background is already centred, so each window gets the same centring
// offset the Cash Shop caves use: left + (W-800)/2, top + (H-600)/2. Read off one v84
// memory capture (tools/v84/v84_mem.bin) on 2026-12-11; Ezorsia has no ITC fix.
struct ItcSite { DWORD origin, back; BYTE expect[20]; int size; int h, w, top, left; };
static const ItcSite kItcSites[] = {
    {0x005AED7D, 0x005AED89, {0x68,0xC8,0,0,0, 0x68,0,1,0,0, 0x57, 0x57}, 12, 0xC8, 0x100, 0, 0},
    {0x005AED95, 0x005AEDA2, {0x6A,0x6E, 0x68,0,1,0,0, 0x68,0xC8,0,0,0, 0x57}, 13, 0x6E, 0x100, 0xC8, 0},
    {0x005AEDB1, 0x005AEDBE, {0x6A,0x6C, 0x68,0,1,0,0, 0x68,0x36,1,0,0, 0x57}, 13, 0x6C, 0x100, 0x136, 0},
    {0x005AEDCD, 0x005AEDDD, {0x68,0xB4,0,0,0, 0x68,0,1,0,0, 0x68,0xA2,1,0,0, 0x57}, 16, 0xB4, 0x100, 0x1A2, 0},
    {0x005AEDED, 0x005AEDFB, {0x6A,0x4E, 0x68,0xFD,1,0,0, 0x6A,0x11, 0x68,0x10,1,0,0}, 14, 0x4E, 0x1FD, 0x11, 0x110},
    {0x005AEE0A, 0x005AEE18, {0x6A,0x30, 0x68,0xFD,1,0,0, 0x6A,0x62, 0x68,0x11,1,0,0}, 14, 0x30, 0x1FD, 0x62, 0x111},
    {0x005AEE27, 0x005AEE3B, {0x68,0x6D,1,0,0, 0x68,0xFD,1,0,0, 0x68,0x91,0,0,0, 0x68,0x11,1,0,0}, 20, 0x16D, 0x1FD, 0x91, 0x111},
    {0x005AEE4A, 0x005AEE5B, {0x6A,0x38, 0x68,0x21,2,0,0, 0x68,0x13,2,0,0, 0x68,0xFF,0,0,0}, 17, 0x38, 0x221, 0x213, 0xFF},
};
static int g_itcArg[8][4];   // per site: h, w, top, left as pushed
static DWORD g_itcBack[8];
static bool g_itcDone = false;

#define ITC_CAVE(n) __declspec(naked) static void ItcFix##n() { \
    __asm push dword ptr [g_itcArg + (n * 16)] \
    __asm push dword ptr [g_itcArg + (n * 16 + 4)] \
    __asm push dword ptr [g_itcArg + (n * 16 + 8)] \
    __asm push dword ptr [g_itcArg + (n * 16 + 12)] \
    __asm jmp dword ptr [g_itcBack + (n * 4)] }
ITC_CAVE(0) ITC_CAVE(1) ITC_CAVE(2) ITC_CAVE(3) ITC_CAVE(4) ITC_CAVE(5) ITC_CAVE(6) ITC_CAVE(7)
#undef ITC_CAVE
static void (*const kItcCaves[8])() = {ItcFix0, ItcFix1, ItcFix2, ItcFix3, ItcFix4, ItcFix5, ItcFix6, ItcFix7};

static void ApplyItcFix(int dx, int dy) {
    // Validate all eight before writing any; another client build keeps the vanilla MTS.
    for (const auto& s : kItcSites) {
        MEMORY_BASIC_INFORMATION mbi{};
        if (!VirtualQuery((void*)s.origin, &mbi, sizeof(mbi)) || mbi.State != MEM_COMMIT ||
            mbi.Protect & (PAGE_NOACCESS | PAGE_GUARD) || memcmp((void*)s.origin, s.expect, s.size) != 0) return;
    }
    for (int i = 0; i < 8; i++) {
        const ItcSite& s = kItcSites[i];
        g_itcArg[i][0] = s.h; g_itcArg[i][1] = s.w; g_itcArg[i][2] = s.top + dy; g_itcArg[i][3] = s.left + dx;
        g_itcBack[i] = s.back;
    }
    for (int i = 0; i < 8; i++) {
        const ItcSite& s = kItcSites[i];
        BYTE code[20];
        memset(code, 0x90, sizeof(code));
        code[0] = 0xE9;
        *(int*)(code + 1) = (int)((DWORD_PTR)kItcCaves[i] - s.origin - 5);
        if (!Poke(s.origin, code, s.size)) {
            for (int j = 0; j <= i; j++) Poke(kItcSites[j].origin, kItcSites[j].expect, kItcSites[j].size);
            return;
        }
    }
    g_itcDone = true;
}
