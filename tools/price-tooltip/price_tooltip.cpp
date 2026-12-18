// price-tooltip: every tradeable item's tooltip ends with its estimated market price, e.g. "MARKET PRICE : 50k-100k".
//
// Server: opcode 0x7FFD {short n, n x (int itemId, string band)} (server.bot.shop.PriceTooltip): the whole table on login,
// then only changed entries; an empty band removes the line. Opcode 0x7FFC, same body: the equips the player holds,
// priced per copy and keyed by a hash of the stats below (PriceTooltip.key), replacing the last set; an equip tooltip
// prefers its copy's price. A client without this DLL drops the unknown opcodes.
// The table lives in memory: a hover is one hash lookup, no network.
//
// v84 addresses, read from tools/v84/v84_mem.bin:
//   0x49B4D5 the only call of CClientSocket::ProcessPacket 0x49B502 (thiscall, CInPacket*); retargeted here, so the
//            userinfo-tooltip prologue patch on 0x49B502 still runs. CInPacket: +8 buffer, +0xC length, +0x14 offset.
//   0x92C450 show item tooltip -> 0x91DEB0 equip builder / 0x923E63 bundle builder (id at [ebp+0x10]).
//   Equip: 0x91F0CA is where every path meets after the upgrades / hammer line, before the description is measured
//          (8B 4D 10 8B 01: mov ecx,[ebp+10h]; mov eax,[ecx]); tooltip at [ebp-0x24], &item id (secure) at [ebp-0x28].
//          0x92A310 add line (thiscall, labelFont 0xF, valueFont 0x11 bold, ZXString label, ZXString value, 1, 0x3E9; ret 0x18),
//          the same call as the stat lines (0x91D5A4).
//   Bundle: 0x924BE0 `call 0x428D1A` (ZXString c_str, ecx = &description [ebp-0x20]) right before the description is
//          measured (0x92AE65) and sized; the price is appended to the description there.
//   GW_ItemSlotEquip (copy 0x4EA9C9): secure bytes nRUC +0x28, nCUC +0x2E (0x477526 read, cdecl (field, [field+2]));
//          stat getters (thiscall, short) STR..JUMP as the stat block 0x9226CB calls them.
//   0x429824 ZXString append (thiscall, const char*, len; ret 8); 0x429231 secure int get.
#include <windows.h>

namespace {
const unsigned short OP = 0x7FFD, OP_COPY = 0x7FFC;
const DWORD PP_CALL = 0x49B4D5, PROCESS_PACKET = 0x49B502;
const DWORD EQ_AT = 0x91F0CA, ADD_LINE = 0x92A310;
const DWORD BD_CALL = 0x924BE0, CSTR = 0x428D1A, APPEND = 0x429824, SECURE_GET = 0x429231;

typedef void(__thiscall* Process_t)(void*, void*);
typedef int(__thiscall* SecureGet_t)(void*);
typedef void*(__thiscall* Append_t)(void*, const char*, int);
typedef int(__thiscall* AddLine_t)(void*, int, int, DWORD, DWORD, int, int);
typedef unsigned char(__cdecl* SecureByte_t)(void*, DWORD);
typedef short(__thiscall* Stat_t)(void*);
const DWORD STATS[15] = {0x7B5D7B, 0x7B5D8A, 0x7B5D99, 0x7B6932, 0x922CA4, 0x922CB3, 0x922CC2, 0x922CD1,
                         0x922CE0, 0x922CEF, 0x922D01, 0x922D16, 0x922D2B, 0x922D40, 0x922D55};

// ponytail: fixed open-addressing tables; ~20k priced ids and a few hundred held copies fit with room.
const int SLOTS = 1 << 16, COPY_SLOTS = 1 << 10, TEXT = 16;
struct Slot { int id; char text[TEXT]; };
Slot g_table[SLOTS], g_copies[COPY_SLOTS];

Slot* slot(Slot* t, int size, int id) {
    unsigned h = ((unsigned)id * 2654435761u) >> 16;
    for (int i = 0; i < size; i++) {
        Slot* s = &t[(h + i) & (size - 1)];
        if (s->id == id || s->id == 0) {
            return s;
        }
    }
    return 0;
}

const char* find(Slot* t, int size, int id) {
    Slot* s = id ? slot(t, size, id) : 0;
    return s && s->id == id && s->text[0] ? s->text : 0;
}

const char* price(int id) {
    return find(g_table, SLOTS, id);
}

// PriceTooltip.key: FNV-1a over id, slots left, scrolls used and the 15 stats
int copyKey(char* item) {
    unsigned v[18];
    v[0] = ((SecureGet_t)SECURE_GET)(item + 0xC);
    v[1] = ((SecureByte_t)0x477526)(item + 0x28, *(DWORD*)(item + 0x2A));
    v[2] = ((SecureByte_t)0x477526)(item + 0x2E, *(DWORD*)(item + 0x30));
    for (int i = 0; i < 15; i++) {
        v[3 + i] = (unsigned)(int)((Stat_t)STATS[i])(item);
    }
    unsigned h = 0x811C9DC5u;
    for (int i = 0; i < 18; i++) {
        h = (h ^ v[i]) * 0x01000193u;
    }
    return h ? (int)h : 1;
}

void prices(Slot* t, int size, const unsigned char* p, const unsigned char* end) {
    if (end - p < 2) {
        return;
    }
    int n = *(unsigned short*)p;
    p += 2;
    for (int i = 0; i < n && end - p >= 6; i++) {
        int id = *(int*)p, len = *(unsigned short*)(p + 4);
        p += 6;
        if (end - p < len) {
            return;
        }
        Slot* s = len < TEXT && id ? slot(t, size, id) : 0;
        if (s) {
            s->id = id;
            memcpy(s->text, p, len);
            s->text[len] = 0;
        }
        p += len;
    }
}

void __fastcall onPacket(void* self, void*, void* pkt) {
    unsigned char* buf = *(unsigned char**)((char*)pkt + 8);
    unsigned len = *(unsigned short*)((char*)pkt + 0xC), off = *(unsigned*)((char*)pkt + 0x14);
    unsigned short op = buf && off + 2 <= len ? *(unsigned short*)(buf + off) : 0;
    if (op == OP || op == OP_COPY) {
        if (op == OP_COPY) {
            memset(g_copies, 0, sizeof g_copies);
        }
        prices(op == OP ? g_table : g_copies, op == OP ? SLOTS : COPY_SLOTS, buf + off + 2, buf + len);
        *(unsigned*)((char*)pkt + 0x14) = len;
        return;
    }
    ((Process_t)PROCESS_PACKET)(self, pkt);
}

DWORD zx(const char* s) {
    DWORD z = 0;
    ((Append_t)APPEND)(&z, s, lstrlenA(s));
    return z;
}

void __cdecl onEquip(char* ebp) {
    char* item = *(char**)(ebp + 0x10);
    const char* p = find(g_copies, COPY_SLOTS, copyKey(item));
    if (!p) {
        p = price(((SecureGet_t)SECURE_GET)(item + 0xC));
    }
    char* tip = *(char**)(ebp - 0x24);
    if (!p || *(int*)(tip + 0x20) >= 32) { // 32 lines fit (+0x24 .. +0x424)
        return;
    }
    char value[TEXT + 2] = " ";
    lstrcatA(value, p);
    // the callee releases both strings it is given
    ((AddLine_t)ADD_LINE)(tip, 0xF, 0x11, zx("MARKET PRICE :"), zx(value), 1, 0x3E9);
}

void __cdecl onBundle(char* ebp, void* desc) {
    const char* p = price(*(int*)(ebp + 0x10));
    if (!p) {
        return;
    }
    const char* d = *(const char**)desc;
    char line[64];
    lstrcpyA(line, d && *d ? "\r\nMarket price: " : "Market price: ");
    lstrcatA(line, p);
    ((Append_t)APPEND)(desc, line, lstrlenA(line));
}

__declspec(naked) void equipStub() {
    __asm {
        pushad
        push ebp
        call onEquip
        add esp, 4
        popad
        mov ecx, [ebp + 0x10]
        mov eax, [ecx]
        push 0x91F0CF
        ret
    }
}

__declspec(naked) void bundleStub() {
    __asm {
        pushad
        push ecx
        push ebp
        call onBundle
        add esp, 8
        popad
        push 0x428D1A
        ret
    }
}

bool calls(DWORD at, DWORD target) {
    return *(unsigned char*)at == 0xE8 && at + 5 + *(DWORD*)(at + 1) == target;
}

void put(DWORD at, const void* src, int n) {
    DWORD old;
    VirtualProtect((void*)at, n, PAGE_EXECUTE_READWRITE, &old);
    memcpy((void*)at, src, n);
    VirtualProtect((void*)at, n, old, &old);
    FlushInstructionCache(GetCurrentProcess(), (void*)at, n);
}

void branch(unsigned char op, DWORD at, const void* to) {
    unsigned char b[5] = {op};
    *(DWORD*)(b + 1) = (DWORD)to - (at + 5);
    put(at, b, 5);
}
}

BOOL APIENTRY DllMain(HMODULE h, DWORD reason, LPVOID) {
    if (reason != DLL_PROCESS_ATTACH) {
        return TRUE;
    }
    DisableThreadLibraryCalls(h);
    static const unsigned char eq[5] = {0x8B, 0x4D, 0x10, 0x8B, 0x01};
    if (!calls(PP_CALL, PROCESS_PACKET) || !calls(BD_CALL, CSTR) || memcmp((void*)EQ_AT, eq, 5) != 0) {
        return TRUE; // not the v84 client this was read from: leave it alone
    }
    branch(0xE8, PP_CALL, &onPacket);
    branch(0xE8, BD_CALL, &bundleStub);
    branch(0xE9, EQ_AT, &equipStub);
    return TRUE;
}
