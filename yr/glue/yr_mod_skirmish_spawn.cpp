// SPDX-License-Identifier: GPL-3.0-or-later
// Direct skirmish launcher for the Android CnCNet-style Mod Shell.
// Reads a simple key=value file named by RA2_NATIVE_SKIRMISH_LAUNCH once per
// engine session, configures Session/Scen/AI slots identically to
// Skirmish_Dialog_Proc's Start Game button (0x617), and lets Select_Game skip
// YR's built-in 800x600 menus directly into Start_Scenario.
// Pure C storage (no C++ STL headers) because yr_units_objs defines WIN32
// under NDK libc++.
#include "always.h"
#include "ccfile.h"
#include "globals.h"
#include "goptions.h"
#include "houstype.h"
#include "multiplayer.h"
#include "netshare.h"
#include "_rules.h"
#include "rules.h"
#include "scenario.h"
#include "session.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

MultiplayerGameMode *First_Game_Mode(void);
MultiplayerGameMode *Get_Current_Game_Mode(void);
void Clear_Vector(DynamicVectorClass<NodeNameType *> *vector);
wchar_t const *__fastcall Narrow_To_Wide(char const *text);

namespace {

char to_lower_ascii(char c)
{
    return (c >= 'A' && c <= 'Z') ? (char)(c - 'A' + 'a') : c;
}

bool is_space_ascii(char c)
{
    return c == ' ' || c == '\t' || c == '\r' || c == '\n';
}

void trim_inplace(char *s)
{
    if (!s) return;
    char *start = s;
    while (*start && is_space_ascii(*start)) ++start;
    if (start != s) memmove(s, start, strlen(start) + 1);
    size_t len = strlen(s);
    while (len > 0 && is_space_ascii(s[len - 1])) s[--len] = '\0';
}

bool streq_icase(char const *a, char const *b)
{
    if (!a || !b) return false;
    while (*a && *b) {
        if (to_lower_ascii(*a) != to_lower_ascii(*b)) return false;
        ++a;
        ++b;
    }
    return *a == '\0' && *b == '\0';
}

void normalize_map_key(char const *in, char *out, size_t cap)
{
    if (!out || cap == 0) return;
    out[0] = '\0';
    if (!in) return;
    size_t n = 0;
    for (size_t i = 0; in[i] && n + 1 < cap; ++i) {
        char c = in[i];
        if (c == '\\') c = '/';
        out[n++] = to_lower_ascii(c);
    }
    out[n] = '\0';
    if (n >= 4 && strcmp(out + n - 4, ".map") == 0) {
        out[n - 4] = '\0';
    }
}

char const *basename_slash(char const *path)
{
    if (!path) return "";
    char const *last = path;
    for (char const *p = path; *p; ++p) {
        if (*p == '/' || *p == '\\') last = p + 1;
    }
    return last;
}

int find_scenario_index(char const *wanted)
{
    if (!wanted || !*wanted || Session.Scenarios.Count() <= 0) return -1;
    char want_norm[260];
    char want_base[128];
    normalize_map_key(wanted, want_norm, sizeof(want_norm));
    normalize_map_key(basename_slash(wanted), want_base, sizeof(want_base));

    int base_match = -1;
    for (int i = 0; i < Session.Scenarios.Count(); ++i) {
        MultiMission *m = Session.Scenarios[i];
        if (!m) continue;
        char const *fn = m->Get_Filename();
        if (!fn || !*fn) continue;
        char cand_norm[260];
        char cand_base[128];
        normalize_map_key(fn, cand_norm, sizeof(cand_norm));
        if (strcmp(cand_norm, want_norm) == 0) {
            return i;
        }
        if (base_match < 0) {
            normalize_map_key(basename_slash(fn), cand_base, sizeof(cand_base));
            if (cand_base[0] && strcmp(cand_base, want_base) == 0) {
                base_match = i;
            }
        }
    }
    return base_match;
}

// Mod Shell return routing: once a session was started by the Android Mod Shell (direct
// skirmish, or a Campaign/Load/Options/Skirmish menu action), every later return to the
// engine's own menus (score screen -> Select_Game, a cancelled dialog -> Main Menu or
// Single Player) ends the engine instead, so Android resumes the Mod Shell screen the
// player came from. Engine data is reset at each engine start, so these reset too.
int g_shell_session = 0;
int g_select_game_entries = 0;

bool shell_return_enabled(void)
{
    char const *v = getenv("RA2_NATIVE_SHELL_RETURN");
    return !(v && v[0] == '0');
}

}  // namespace

int Yr_Mod_Is_Shell_Session(void)
{
    return g_shell_session;
}

int Yr_Mod_Try_Direct_Skirmish(void)
{
    // Called first at every Select_Game menu-loop entry (fixups.json, src/init.cpp).
    ++g_select_game_entries;
    static bool g_launched_once = false;
    if (g_launched_once) return 0;

    char const *path = getenv("RA2_NATIVE_SKIRMISH_LAUNCH");
    if (!path || !*path) return 0;

    FILE *f = fopen(path, "rb");
    if (!f) {
        fprintf(stderr, "mod: direct skirmish file missing: %s\n", path);
        return 0;
    }
    g_launched_once = true;

    char map_name[260];
    char player_name[32];
    map_name[0] = '\0';
    strncpy(player_name, "Commander", sizeof(player_name) - 1);
    player_name[sizeof(player_name) - 1] = '\0';

    int player_side = -2;
    int player_color = -2;
    int player_start = -2;
    int player_team = -1;
    int credits = 10000;
    int unit_count = 0;
    int game_speed = 1;
    int short_game = 1;
    int superweapons = 1;
    int mcv_repacks = 1;
    int crates = 0;
    int build_off_ally = 1;
    int bases = 1;
    int ai_count = 1;
    int ai_diff[8];
    int ai_side[8];
    int ai_color[8];
    int ai_start[8];
    int ai_team[8];
    for (int i = 0; i < 8; ++i) {
        ai_diff[i] = -1;
        ai_side[i] = -2;
        ai_color[i] = -2;
        ai_start[i] = -2;
        ai_team[i] = -1;
    }
    ai_diff[1] = 1;  // Default 1 Medium AI if unspecified

    char line[512];
    while (fgets(line, sizeof(line), f)) {
        char *eq = strchr(line, '=');
        if (!eq) continue;
        *eq = '\0';
        char *key = line;
        char *val = eq + 1;
        trim_inplace(key);
        trim_inplace(val);
        if (key[0] == '\0' || key[0] == ';' || key[0] == '#' || key[0] == '[') continue;

        if (streq_icase(key, "map")) {
            strncpy(map_name, val, sizeof(map_name) - 1);
            map_name[sizeof(map_name) - 1] = '\0';
        } else if (streq_icase(key, "player_name") && val[0]) {
            strncpy(player_name, val, sizeof(player_name) - 1);
            player_name[sizeof(player_name) - 1] = '\0';
        } else if (streq_icase(key, "player_side")) {
            player_side = atoi(val);
        } else if (streq_icase(key, "player_color")) {
            player_color = atoi(val);
        } else if (streq_icase(key, "player_start")) {
            player_start = atoi(val);
        } else if (streq_icase(key, "player_team")) {
            player_team = atoi(val);
        } else if (streq_icase(key, "credits")) {
            credits = atoi(val);
        } else if (streq_icase(key, "unit_count")) {
            unit_count = atoi(val);
        } else if (streq_icase(key, "game_speed")) {
            game_speed = atoi(val);
        } else if (streq_icase(key, "short_game")) {
            short_game = atoi(val) != 0 ? 1 : 0;
        } else if (streq_icase(key, "superweapons")) {
            superweapons = atoi(val) != 0 ? 1 : 0;
        } else if (streq_icase(key, "mcv_repacks")) {
            mcv_repacks = atoi(val) != 0 ? 1 : 0;
        } else if (streq_icase(key, "crates")) {
            crates = atoi(val) != 0 ? 1 : 0;
        } else if (streq_icase(key, "build_off_ally")) {
            build_off_ally = atoi(val) != 0 ? 1 : 0;
        } else if (streq_icase(key, "bases")) {
            bases = atoi(val) != 0 ? 1 : 0;
        } else if (streq_icase(key, "ai_count")) {
            ai_count = atoi(val);
        } else if ((key[0] == 'a' || key[0] == 'A') && (key[1] == 'i' || key[1] == 'I') &&
                   key[2] >= '1' && key[2] <= '7' && key[3] == '_') {
            int slot = key[2] - '0';
            char const *sub = key + 4;
            if (streq_icase(sub, "diff")) ai_diff[slot] = atoi(val);
            else if (streq_icase(sub, "side")) ai_side[slot] = atoi(val);
            else if (streq_icase(sub, "color")) ai_color[slot] = atoi(val);
            else if (streq_icase(sub, "start")) ai_start[slot] = atoi(val);
            else if (streq_icase(sub, "team")) ai_team[slot] = atoi(val);
        }
    }
    fclose(f);
    unsetenv("RA2_NATIVE_SKIRMISH_LAUNCH");
    remove(path);

    if (credits < 0) credits = 10000;
    if (unit_count < 0) unit_count = 0;
    if (unit_count > 10) unit_count = 10;
    if (game_speed < 0) game_speed = 0;
    if (game_speed > 6) game_speed = 6;
    if (ai_count < 0) ai_count = 0;
    if (ai_count > 7) ai_count = 7;

    Session.Type = GAME_SKIRMISH;
    Session.Read_MultiPlayer_Settings();
    Session.Suspended = 0;

    if (Rule && RuleINI && HouseTypes.Count() <= 0) {
        Rule->Do_HouseTypes(*RuleINI);
        Rule->Do_Sides(*RuleINI);
        for (int i = 0; i < HouseTypes.Count(); ++i) {
            if (HouseTypes[i]) HouseTypes[i]->Read_INI(*RuleINI);
        }
    }

    MultiplayerGameMode *mode = Get_Current_Game_Mode();
    if (!mode) mode = First_Game_Mode();
    if (mode) {
        Session.MPGameMode = mode;
        Session.Skirmish.MPGameMode = mode->MPModeIndex;
        Session.Options.MPModeIndex = mode->MPModeIndex;
    }

    int scen_idx = -1;
    bool direct_map_ok = false;
    char direct_map_path[260];
    direct_map_path[0] = '\0';
    if (map_name[0]) {
        if (CCFileClass(map_name).Is_Available()) {
            strncpy(direct_map_path, map_name, sizeof(direct_map_path) - 1);
            direct_map_path[sizeof(direct_map_path) - 1] = '\0';
            direct_map_ok = true;
        } else {
            char alt[260];
            size_t len = strlen(map_name);
            if (len >= sizeof(alt)) len = sizeof(alt) - 1;
            for (size_t i = 0; i < len; ++i) alt[i] = (map_name[i] == '/') ? '\\' : map_name[i];
            alt[len] = '\0';
            if (CCFileClass(alt).Is_Available()) {
                strncpy(direct_map_path, alt, sizeof(direct_map_path) - 1);
                direct_map_path[sizeof(direct_map_path) - 1] = '\0';
                direct_map_ok = true;
            }
        }
    }

    if (direct_map_ok) {
        scen_idx = -1;
        Session.Options.ScenarioIndex = -1;
        Session.Skirmish.ScenIndex = -1;
        strncpy(Session.ScenarioFileName, direct_map_path, sizeof(Session.ScenarioFileName) - 1);
        Session.ScenarioFileName[sizeof(Session.ScenarioFileName) - 1] = '\0';
        strncpy(Scen->ScenarioName, direct_map_path, sizeof(Scen->ScenarioName) - 1);
        Scen->ScenarioName[sizeof(Scen->ScenarioName) - 1] = '\0';
        fprintf(stderr, "mod: direct skirmish fast-path map -> %s\n", direct_map_path);
    } else {
        if (Session.Scenarios.Count() <= 0) {
            Session.Read_Scenario_Descriptions();
        }
        if (Session.Scenarios.Count() <= 0) {
            fprintf(stderr, "mod: direct skirmish aborted: no scenarios loaded\n");
            Session.Type = GAME_NORMAL;
            return 0;
        }

        scen_idx = find_scenario_index(map_name);
        if (scen_idx < 0) {
            fprintf(stderr, "mod: direct skirmish map '%s' not found; using index 0\n", map_name);
            scen_idx = 0;
        }
        Session.Options.ScenarioIndex = scen_idx;
        Session.Skirmish.ScenIndex = scen_idx;
        if (!Set_Scenario_Info_From_Index(scen_idx)) {
            MultiMission *m = Session.Scenarios[scen_idx];
            if (m && m->Get_Filename()) {
                strncpy(Session.ScenarioFileName, m->Get_Filename(), sizeof(Session.ScenarioFileName) - 1);
                Session.ScenarioFileName[sizeof(Session.ScenarioFileName) - 1] = '\0';
                strncpy(Scen->ScenarioName, m->Get_Filename(), sizeof(Scen->ScenarioName) - 1);
                Scen->ScenarioName[sizeof(Scen->ScenarioName) - 1] = '\0';
            }
        }
    }

    strncpy(Session.Handle, player_name, sizeof(Session.Handle) - 1);
    Session.Handle[sizeof(Session.Handle) - 1] = '\0';
    Session.Set_Side(player_side, true);
    Session.Set_Color(player_color, true);
    Session.Start = player_start;
    Session.Team = player_team;

    int active_ai = 0;
    for (int slot = 1; slot <= 7; ++slot) {
        int d = ai_diff[slot];
        int type = 1;
        if (d == 0 || d == 1 || d == 2) {
            ++active_ai;
            Session.Options.AISlots.Difficulties[slot] = d;
            Session.Options.AISlots.Countries[slot] = ai_side[slot];
            Session.Options.AISlots.Colors[slot] = ai_color[slot];
            Session.Options.AISlots.Starts[slot] = ai_start[slot];
            Session.Options.AISlots.Allies[slot] = ai_team[slot];
            type = (d == 0) ? 4 : (d == 1 ? 5 : 6);
        } else {
            Session.Options.AISlots.Difficulties[slot] = -1;
            Session.Options.AISlots.Countries[slot] = -2;
            Session.Options.AISlots.Colors[slot] = -2;
            Session.Options.AISlots.Starts[slot] = -2;
            Session.Options.AISlots.Allies[slot] = -1;
        }
        Session.Skirmish.SlotData[slot][0] = type;
        Session.Skirmish.SlotData[slot][1] = ai_side[slot];
        Session.Skirmish.SlotData[slot][2] = ai_color[slot];
    }
    if (active_ai == 0) {
        // Guarantee at least one AI opponent so skirmish always starts cleanly.
        active_ai = 1;
        Session.Options.AISlots.Difficulties[1] = 1;
        Session.Options.AISlots.Countries[1] = -2;
        Session.Options.AISlots.Colors[1] = -2;
        Session.Options.AISlots.Starts[1] = -2;
        Session.Options.AISlots.Allies[1] = -1;
        Session.Skirmish.SlotData[1][0] = 5;
        Session.Skirmish.SlotData[1][1] = -2;
        Session.Skirmish.SlotData[1][2] = -2;
    }
    Session.Options.AIPlayers = active_ai;

    Clear_Vector(&Session.Players);
    NodeNameType *who = new NodeNameType;
    if (who) {
        memset(who, 0, sizeof(*who));
        wchar_t const *wname = Narrow_To_Wide(Session.Handle);
        if (wname) {
            int wi = 0;
            while (wi < 19 && wname[wi]) {
                who->Name[wi] = wname[wi];
                ++wi;
            }
            who->Name[wi] = 0;
        }
        who->Slot.Country = Session.House;
        who->Slot.ColorIdx = Session.PrefColor;
        who->Slot.Start = Session.Start;
        who->Slot.Team = Session.Team;
        who->Slot.Time = -1;
        Session.Players.Add(who);
    }
    Session.Assign_Random_Choices();

    Session.Options.Bases = (bases != 0);
    Session.Options.Credits = credits;
    Session.Options.UnitCount = unit_count;
    Session.Options.GameSpeed = game_speed;
    Options.GameSpeed = game_speed;
    Session.Options.ShortGame = (short_game != 0);
    Session.Options.SWAllowed = (superweapons != 0);
    Session.Options.BuildOffAlly = (build_off_ally != 0);
    Session.Options.MCVRedeploy = (mcv_repacks != 0);
    Session.Options.Goodies = (crates != 0);
    Session.Options.FogOfWar = false;
    Session.Options.BridgeDestruction = true;
    Session.Options.HarvTruce = false;
    Session.Options.CrapEngineers = false;

    Session.Skirmish.GameSpeed = game_speed;
    Session.Skirmish.Credits = credits;
    Session.Skirmish.UnitCount = unit_count;
    Session.Skirmish.ShortGame = Session.Options.ShortGame;
    Session.Skirmish.SuperWeaponsAllowed = Session.Options.SWAllowed;
    Session.Skirmish.BuildOffAlly = Session.Options.BuildOffAlly;
    Session.Skirmish.MCVRepacks = Session.Options.MCVRedeploy;
    Session.Skirmish.CratesAppear = Session.Options.Goodies;

    fprintf(stderr, "mod: direct skirmish launch -> %s (scen=%d, side=%d, ai=%d, credits=%d, units=%d)\n",
            Scen->ScenarioName, scen_idx, player_side, active_ai, credits, unit_count);
    if (shell_return_enabled()) g_shell_session = 1;
    return 1;
}

int Yr_Mod_Initial_Menu_Selection(void)
{
    // A later Select_Game entry of a Mod Shell session (after the score screen, an
    // aborted mission, or a failed scenario start): back to the Mod Shell (case 7 ends
    // Select_Game without the Exit-Game question).
    if (g_shell_session && g_select_game_entries > 1) {
        fprintf(stderr, "mod: shell session: game over -> back to the Mod Shell\n");
        return 7;
    }
    static bool g_menu_action_consumed = false;
    if (g_menu_action_consumed) return 0x12;

    char const *action = getenv("RA2_NATIVE_MENU_ACTION");
    if (!action || !*action) return 0x12;

    g_menu_action_consumed = true;
    char buf[32];
    strncpy(buf, action, sizeof(buf) - 1);
    buf[sizeof(buf) - 1] = '\0';
    trim_inplace(buf);
    unsetenv("RA2_NATIVE_MENU_ACTION");

    int sel = 0x12;
    if (streq_icase(buf, "campaign")) {
        sel = 8;
    } else if (streq_icase(buf, "load")) {
        sel = 9;
    } else if (streq_icase(buf, "options")) {
        sel = 5;
    } else if (streq_icase(buf, "skirmish")) {
        sel = 11;
    }
    if (sel != 0x12) {
        fprintf(stderr, "mod: initial menu action=%s -> selection=%d\n", buf, sel);
        if (shell_return_enabled()) g_shell_session = 1;
    }
    return sel;
}

int Yr_Mod_Shell_Menu_Redirect(int selection)
{
    // Inside a Mod Shell session the engine's Main Menu (0x12) and Single Player menu (1)
    // are never shown: a closed Options dialog, a cancelled Campaign or Load Game, or a
    // cancelled Skirmish dialog returns to the Mod Shell instead.
    if (!g_shell_session) return selection;
    if (selection == 0x12 || selection == 1) {
        fprintf(stderr, "mod: shell session: menu %d -> back to the Mod Shell\n", selection);
        return 7;
    }
    return selection;
}
