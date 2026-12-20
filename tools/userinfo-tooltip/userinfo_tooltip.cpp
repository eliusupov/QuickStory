// userinfo-tooltip: hovering an item in another character's Character Info > Item List shows
// the same tooltip as an item in your own inventory, with that item's real stats.
//
// Server: after CHAR_INFO it sends opcode 0x7FFE {int charId, byte n, n x item (GW_ItemSlotBase
// encoding, no position)} (PacketCreator.charInfoItems). A client without this DLL drops the
// unknown opcode (ProcessPacket falls through), so friends' plain clients are unaffected.
//
// v84 addresses, read from tools/v84/v84_mem.bin:
//   0x49B502 CClientSocket::ProcessPacket (thiscall, CInPacket&) - starts `mov eax,0xACE930`
//   0x4EA719 GW_ItemSlotBase::Decode (cdecl, ZRef<GW_ItemSlotBase>* out, CInPacket*)
//   0x4066C9 / 0x4066FF  CInPacket::Decode1 / Decode4; CInPacket: +8 buffer, +0xC length, +0x14 offset
//   0x429231 ZtlSecureTear<int> get (thiscall) - item id at GW_ItemSlotBase+0xC, list entries 12 bytes
//   [0xC472D4] CUIUserInfo; +0x71C the item list's ids (count at [-4]) built by 0x93A8D3
//   0xB8FB2C the Item List window's second vtable, mouse-move slot (default 0x424F3A); the
//            Wishlist window's own handler 0x934FB5 is the model: rows 0x28 apart from y 0x20,
//            scroll bar at this+0x74 (+0x38 position), screen origin from vfuncs +0x2C/+0x30
//   0x91A417 CUIToolTip ctor, 0x91CA58 hide, 0x92C450 show item (x, y, item, ctx, 0,0,0,0)
//   0xB8FB1C the Item List window's third vtable, scalar deleting destructor 0x935DA4
//   0x48729A tooltip context ctor (0x2C bytes); the inventory sets +0x10 = 1
#include <windows.h>

namespace {
const unsigned short OP = 0x7FFE;
const DWORD PROCESS_PACKET = 0x49B502, VT_MOUSE = 0xB8FB2C, VT_DELETE = 0xB8FB1C, DELETE_FN = 0x935DA4;

typedef unsigned char(__thiscall* Decode1_t)(void*);
typedef int(__thiscall* Decode4_t)(void*);
typedef int(__thiscall* SecureGet_t)(void*);
typedef void(__cdecl* ItemDecode_t)(void* zref, void* pkt);
typedef void(__thiscall* Ctor_t)(void*);
typedef void(__thiscall* Show_t)(void*, int, int, void*, void*, int, int, int, int);
typedef int(__thiscall* Abs_t)(void*);
typedef void(__fastcall* Process_t)(void*, void*, void*);
typedef void*(__thiscall* Delete_t)(void*, int);

const Decode1_t Decode1 = (Decode1_t)0x4066C9;
const Decode4_t Decode4 = (Decode4_t)0x4066FF;
const SecureGet_t SecureGet = (SecureGet_t)0x429231;
const ItemDecode_t ItemDecode = (ItemDecode_t)0x4EA719;
const Ctor_t TipCtor = (Ctor_t)0x91A417, TipHide = (Ctor_t)0x91CA58, CtxCtor = (Ctor_t)0x48729A;
const Show_t TipShow = (Show_t)0x92C450;

struct ZRef { void* head; void* p; };

// ponytail: the last target's items are kept, earlier ones leak (a few hundred bytes per Character Info opened); release them if a session ever runs out.
const int MAX_ITEMS = 64;
int g_ids[MAX_ITEMS];
void* g_items[MAX_ITEMS];
int g_n;

alignas(16) unsigned char g_tip[0x600]; // the Wishlist window is 0x5C0 bytes with its CUIToolTip at +0x94
bool g_tipMade, g_tipShown;
unsigned char g_tramp[16];

void items(void* pkt) {
    Decode4(pkt); // character id: the list always belongs to the window just opened
    int n = Decode1(pkt);
    g_n = 0;
    for (int i = 0; i < n; i++) {
        ZRef z = {0, 0};
        ItemDecode(&z, pkt);
        if (z.p && g_n < MAX_ITEMS) {
            g_ids[g_n] = SecureGet((char*)z.p + 0xC);
            g_items[g_n++] = z.p;
        }
    }
}

void __fastcall onPacket(void* self, void*, void* pkt) {
    unsigned char* buf = *(unsigned char**)((char*)pkt + 8);
    unsigned len = *(unsigned short*)((char*)pkt + 0xC), off = *(unsigned*)((char*)pkt + 0x14);
    if (buf && off + 2 <= len && *(unsigned short*)(buf + off) == OP) {
        *(unsigned*)((char*)pkt + 0x14) = off + 2;
        items(pkt);
        return;
    }
    ((Process_t)(void*)g_tramp)(self, 0, pkt);
}

void hide() {
    if (g_tipShown) {
        TipHide(g_tip);
        g_tipShown = false;
    }
}

int __fastcall onMouseMove(void* self, void*, int x, int y) {
    void* ui = *(void**)0xC472D4;
    char* list = ui ? *(char**)((char*)ui + 0x71C) : 0;
    void* bar = *(void**)((char*)self + 0x74);
    int count = list ? ((int*)list)[-1] : 0, pos = bar ? *(int*)((char*)bar + 0x38) : 0;
    for (int r = 0; r < 3 && pos + r < count; r++) {
        int top = 0x20 + r * 0x28;
        if (x < 0x11 || x > 0xE0 || y < top || y >= top + 0x20) {
            continue;
        }
        int id = SecureGet(list + (pos + r) * 12);
        for (int i = 0; i < g_n; i++) {
            if (g_ids[i] != id) {
                continue;
            }
            if (!g_tipMade) {
                TipCtor(g_tip);
                g_tipMade = true;
            }
            unsigned char ctx[0x2C];
            CtxCtor(ctx);
            *(int*)(ctx + 0x10) = 1;
            void** vt = *(void***)self;
            int ax = ((Abs_t)vt[0x2C / 4])(self), ay = ((Abs_t)vt[0x30 / 4])(self);
            TipShow(g_tip, ax + x + 0x14, ay + y + 0x14, g_items[i], ctx, 0, 0, 0, 0);
            g_tipShown = true;
            return 0;
        }
    }
    hide();
    return 0;
}

// closing the window deletes it without another mouse move, so the tooltip would stay up
void* __fastcall onDelete(void* self, void*, int flags) {
    hide();
    return ((Delete_t)DELETE_FN)(self, flags);
}

bool same(DWORD at, const unsigned char* want, int n) {
    return memcmp((void*)at, want, n) == 0;
}

void put(DWORD at, const void* src, int n) {
    DWORD old;
    VirtualProtect((void*)at, n, PAGE_EXECUTE_READWRITE, &old);
    memcpy((void*)at, src, n);
    VirtualProtect((void*)at, n, old, &old);
    FlushInstructionCache(GetCurrentProcess(), (void*)at, n);
}
}

BOOL APIENTRY DllMain(HMODULE h, DWORD reason, LPVOID) {
    if (reason != DLL_PROCESS_ATTACH) {
        return TRUE;
    }
    DisableThreadLibraryCalls(h);
    static const unsigned char prologue[5] = {0xB8, 0x30, 0xE9, 0xAC, 0x00}; // mov eax, 0xACE930
    if (!same(PROCESS_PACKET, prologue, 5) || *(DWORD*)VT_MOUSE != 0x424F3A || *(DWORD*)VT_DELETE != DELETE_FN) {
        return TRUE; // not the v84 client this was read from: leave it alone
    }
    DWORD old;
    VirtualProtect(g_tramp, sizeof g_tramp, PAGE_EXECUTE_READWRITE, &old);
    memcpy(g_tramp, prologue, 5);
    g_tramp[5] = 0xE9;
    *(DWORD*)(g_tramp + 6) = (PROCESS_PACKET + 5) - (DWORD)(g_tramp + 10);
    unsigned char jmp[5] = {0xE9};
    *(DWORD*)(jmp + 1) = (DWORD)&onPacket - (PROCESS_PACKET + 5);
    put(PROCESS_PACKET, jmp, 5);
    DWORD fn = (DWORD)&onMouseMove;
    put(VT_MOUSE, &fn, 4);
    fn = (DWORD)&onDelete;
    put(VT_DELETE, &fn, 4);
    return TRUE;
}
