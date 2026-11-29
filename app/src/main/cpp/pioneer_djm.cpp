// TurnTablet - Pioneer DJ DJM userspace driver. GPL-2 derived; see pioneer_djm.h.
//
// Kernel references are to torvalds/linux master as fetched 2026-11-29; line
// numbers drift, the entry names do not.

#include "pioneer_djm.h"

#include <cstdarg>
#include <cstdio>
#include <cstring>

namespace tt {
namespace djm {
namespace {

#define DJM_OPTS(a) a, static_cast<uint8_t>(sizeof(a) / sizeof((a)[0]))
#define DJM_CTLS(a) a, static_cast<uint8_t>(sizeof(a) / sizeof((a)[0]))

// ---- routing option tables: mixer_quirks.c, snd_djm_opts_* (~L4062-4271) ----
// "Input N Capture Switch" = USB capture pair N; "Output N Playback Switch" =
// USB playback pair N. defaultValue is the option at the kernel's
// default_value index in SND_DJM_CTL(...).

// snd_djm_opts_cap_level (common: -19/-15/-10/-5 dB)
const uint16_t kCapLevel[] = {0x0000, 0x0100, 0x0200, 0x0300};
// snd_djm_opts_a9_cap_level / snd_djm_opts_v10_cap_level (+15 .. 0 dB)
const uint16_t kCapLevelHigh[] = {0x0000, 0x0100, 0x0200, 0x0300, 0x0400, 0x0500};

// DJM-250MK2 and DJM-450 share identical option lists
// (snd_djm_opts_250mk2_* and snd_djm_opts_450_*).
const uint16_t k250Cap1[] = {0x0103, 0x0100, 0x0106, 0x0107, 0x0108, 0x0109, 0x010d, 0x010a};
const uint16_t k250Cap2[] = {0x0203, 0x0200, 0x0206, 0x0207, 0x0208, 0x0209, 0x020d, 0x020a};
const uint16_t k250Cap3[] = {0x030a, 0x0311, 0x0312, 0x0307, 0x0308, 0x0309, 0x030d};
const uint16_t kPb1[] = {0x0100, 0x0101, 0x0104};
const uint16_t kPb2[] = {0x0200, 0x0201, 0x0204};
const uint16_t kPb3[] = {0x0300, 0x0301, 0x0304};

// snd_djm_ctls_250mk2 / snd_djm_ctls_450. The 250MK2 entry in
// quirks-table.h warns that its "Control Tone" captures are silent until the
// official software has talked to it; nobody has decoded that handshake.
const Control k250Controls[] = {
    {"Master Input Level Capture Switch", kWIndexCaptureLevel, 0x0000, DJM_OPTS(kCapLevel)},
    {"Input 1 Capture Switch", kWIndexCapture, 0x0106, DJM_OPTS(k250Cap1)},
    {"Input 2 Capture Switch", kWIndexCapture, 0x0206, DJM_OPTS(k250Cap2)},
    {"Input 3 Capture Switch", kWIndexCapture, 0x030a, DJM_OPTS(k250Cap3)},
    {"Output 1 Playback Switch", kWIndexPlayback, 0x0100, DJM_OPTS(kPb1)},
    {"Output 2 Playback Switch", kWIndexPlayback, 0x0201, DJM_OPTS(kPb2)},
    {"Output 3 Playback Switch", kWIndexPlayback, 0x0304, DJM_OPTS(kPb3)},
};

// DJM-750 (original, 08e4:017f): snd_djm_opts_750_*, snd_djm_ctls_750. No
// LINE (0x00) on inputs 1 and 4, CD/LINE (0x01) instead; no playback switches.
const uint16_t k750Cap1[] = {0x0101, 0x0103, 0x0106, 0x0107, 0x0108, 0x0109, 0x010a, 0x010f};
const uint16_t k750Cap2[] = {0x0200, 0x0201, 0x0206, 0x0207, 0x0208, 0x0209, 0x020a, 0x020f};
const uint16_t k750Cap3[] = {0x0300, 0x0301, 0x0306, 0x0307, 0x0308, 0x0309, 0x030a, 0x030f};
const uint16_t k750Cap4[] = {0x0401, 0x0403, 0x0406, 0x0407, 0x0408, 0x0409, 0x040a, 0x040f};
const Control k750Controls[] = {
    {"Master Input Level Capture Switch", kWIndexCaptureLevel, 0x0000, DJM_OPTS(kCapLevel)},
    {"Input 1 Capture Switch", kWIndexCapture, 0x0106, DJM_OPTS(k750Cap1)},
    {"Input 2 Capture Switch", kWIndexCapture, 0x0206, DJM_OPTS(k750Cap2)},
    {"Input 3 Capture Switch", kWIndexCapture, 0x0300, DJM_OPTS(k750Cap3)},
    {"Input 4 Capture Switch", kWIndexCapture, 0x0401, DJM_OPTS(k750Cap4)},
};

// DJM-850 (08e4:0163): snd_djm_opts_850_*, snd_djm_ctls_850. Capture only, no
// playback switches. LINE is code 0x01 here (Model::swapLineCodes).
const uint16_t k850Cap1[] = {0x0100, 0x0103, 0x0106, 0x0107, 0x0108, 0x0109, 0x010a, 0x010f};
const uint16_t k850Cap2[] = {0x0200, 0x0201, 0x0206, 0x0207, 0x0208, 0x0209, 0x020a, 0x020f};
const uint16_t k850Cap3[] = {0x0300, 0x0301, 0x0306, 0x0307, 0x0308, 0x0309, 0x030a, 0x030f};
const uint16_t k850Cap4[] = {0x0400, 0x0403, 0x0406, 0x0407, 0x0408, 0x0409, 0x040a, 0x040f};
const Control k850Controls[] = {
    {"Master Input Level Capture Switch", kWIndexCaptureLevel, 0x0000, DJM_OPTS(kCapLevel)},
    {"Input 1 Capture Switch", kWIndexCapture, 0x0103, DJM_OPTS(k850Cap1)},
    {"Input 2 Capture Switch", kWIndexCapture, 0x0200, DJM_OPTS(k850Cap2)},
    {"Input 3 Capture Switch", kWIndexCapture, 0x0300, DJM_OPTS(k850Cap3)},
    {"Input 4 Capture Switch", kWIndexCapture, 0x0403, DJM_OPTS(k850Cap4)},
};

// DJM-900NXS2 and DJM-750MK2 share the capture lists
// (snd_djm_opts_900nxs2_cap* == snd_djm_opts_750mk2_cap*).
const uint16_t kNxs2Cap1[] = {0x0100, 0x0102, 0x0103, 0x0106, 0x0107, 0x0108, 0x0109, 0x010a};
const uint16_t kNxs2Cap2[] = {0x0200, 0x0202, 0x0203, 0x0206, 0x0207, 0x0208, 0x0209, 0x020a};
const uint16_t kNxs2Cap3[] = {0x0300, 0x0302, 0x0303, 0x0306, 0x0307, 0x0308, 0x0309, 0x030a};
const uint16_t kNxs2Cap4[] = {0x0400, 0x0402, 0x0403, 0x0406, 0x0407, 0x0408, 0x0409, 0x040a};
const uint16_t kNxs2Cap5[] = {0x0507, 0x0508, 0x0509, 0x050a, 0x0511, 0x0512, 0x0513, 0x0514};

// snd_djm_ctls_900nxs2
const Control kNxs2Controls[] = {
    {"Master Input Level Capture Switch", kWIndexCaptureLevel, 0x0000, DJM_OPTS(kCapLevel)},
    {"Input 1 Capture Switch", kWIndexCapture, 0x0103, DJM_OPTS(kNxs2Cap1)},
    {"Input 2 Capture Switch", kWIndexCapture, 0x0203, DJM_OPTS(kNxs2Cap2)},
    {"Input 3 Capture Switch", kWIndexCapture, 0x0303, DJM_OPTS(kNxs2Cap3)},
    {"Input 4 Capture Switch", kWIndexCapture, 0x0403, DJM_OPTS(kNxs2Cap4)},
    {"Input 5 Capture Switch", kWIndexCapture, 0x050a, DJM_OPTS(kNxs2Cap5)},
};

// snd_djm_ctls_750mk2
const Control k750Mk2Controls[] = {
    {"Master Input Level Capture Switch", kWIndexCaptureLevel, 0x0000, DJM_OPTS(kCapLevel)},
    {"Input 1 Capture Switch", kWIndexCapture, 0x0103, DJM_OPTS(kNxs2Cap1)},
    {"Input 2 Capture Switch", kWIndexCapture, 0x0203, DJM_OPTS(kNxs2Cap2)},
    {"Input 3 Capture Switch", kWIndexCapture, 0x0303, DJM_OPTS(kNxs2Cap3)},
    {"Input 4 Capture Switch", kWIndexCapture, 0x0403, DJM_OPTS(kNxs2Cap4)},
    {"Input 5 Capture Switch", kWIndexCapture, 0x050a, DJM_OPTS(kNxs2Cap5)},
    {"Output 1 Playback Switch", kWIndexPlayback, 0x0100, DJM_OPTS(kPb1)},
    {"Output 2 Playback Switch", kWIndexPlayback, 0x0201, DJM_OPTS(kPb2)},
    {"Output 3 Playback Switch", kWIndexPlayback, 0x0304, DJM_OPTS(kPb3)},
};

// DJM-A9: snd_djm_opts_a9_*, snd_djm_ctls_a9. Pair 1 is the master
// recording; mixer channels 1-4 are pairs 2-5. No LINE (0x00) option, only
// CD/LINE (0x01).
const uint16_t kA9Master[] = {0x0107, 0x0108, 0x0109, 0x010a, 0x010e, 0x0111, 0x0112,
                              0x0113, 0x0114, 0x0131, 0x0132, 0x0133, 0x0134};
const uint16_t kA9Cap2[] = {0x0201, 0x0202, 0x0203, 0x0205, 0x0206,
                            0x0207, 0x0208, 0x0209, 0x020a, 0x020e};
const uint16_t kA9Cap3[] = {0x0301, 0x0302, 0x0303, 0x0305, 0x0306,
                            0x0307, 0x0308, 0x0309, 0x030a, 0x030e};
const uint16_t kA9Cap4[] = {0x0401, 0x0402, 0x0403, 0x0405, 0x0406,
                            0x0407, 0x0408, 0x0409, 0x040a, 0x040e};
const uint16_t kA9Cap5[] = {0x0501, 0x0502, 0x0503, 0x0505, 0x0506,
                            0x0507, 0x0508, 0x0509, 0x050a, 0x050e};
const Control kA9Controls[] = {
    {"Master Input Level Capture Switch", kWIndexCaptureLevel, 0x0000, DJM_OPTS(kCapLevelHigh)},
    {"Master Input Capture Switch", kWIndexCapture, 0x010a, DJM_OPTS(kA9Master)},
    {"Input 1 Capture Switch", kWIndexCapture, 0x0203, DJM_OPTS(kA9Cap2)},
    {"Input 2 Capture Switch", kWIndexCapture, 0x0303, DJM_OPTS(kA9Cap3)},
    {"Input 3 Capture Switch", kWIndexCapture, 0x0403, DJM_OPTS(kA9Cap4)},
    {"Input 4 Capture Switch", kWIndexCapture, 0x0503, DJM_OPTS(kA9Cap5)},
};

// DJM-V10: snd_djm_opts_v10_*, snd_djm_ctls_v10. Channels 2 and 5 have no
// PHONO option. "playback channels are fixed and controlled by hardware
// knobs on the mixer" - so no playback switches.
const uint16_t kV10Cap1[] = {0x0103, 0x0100, 0x0102, 0x0106, 0x0110, 0x0107,
                             0x0108, 0x0109, 0x010a, 0x0121, 0x0122};
const uint16_t kV10Cap2[] = {0x0200, 0x0202, 0x0206, 0x0210, 0x0207,
                             0x0208, 0x0209, 0x020a, 0x0221, 0x0222};
const uint16_t kV10Cap3[] = {0x0303, 0x0300, 0x0302, 0x0306, 0x0310, 0x0307,
                             0x0308, 0x0309, 0x030a, 0x0321, 0x0322};
const uint16_t kV10Cap4[] = {0x0403, 0x0400, 0x0402, 0x0406, 0x0410, 0x0407,
                             0x0408, 0x0409, 0x040a, 0x0421, 0x0422};
const uint16_t kV10Cap5[] = {0x0500, 0x0502, 0x0506, 0x0510, 0x0507,
                             0x0508, 0x0509, 0x050a, 0x0521, 0x0522};
const uint16_t kV10Cap6[] = {0x0603, 0x0600, 0x0602, 0x0606, 0x0610, 0x0607,
                             0x0608, 0x0609, 0x060a, 0x0621, 0x0622};
const Control kV10Controls[] = {
    {"Master Input Level Capture Switch", kWIndexCaptureLevel, 0x0000, DJM_OPTS(kCapLevelHigh)},
    {"Input 1 Capture Switch", kWIndexCapture, 0x0102, DJM_OPTS(kV10Cap1)},
    {"Input 2 Capture Switch", kWIndexCapture, 0x0206, DJM_OPTS(kV10Cap2)},
    {"Input 3 Capture Switch", kWIndexCapture, 0x0303, DJM_OPTS(kV10Cap3)},
    {"Input 4 Capture Switch", kWIndexCapture, 0x0403, DJM_OPTS(kV10Cap4)},
    {"Input 5 Capture Switch", kWIndexCapture, 0x0500, DJM_OPTS(kV10Cap5)},
    {"Input 6 Capture Switch", kWIndexCapture, 0x0603, DJM_OPTS(kV10Cap6)},
};

// ---- models: quirks-table.h entries (all iface 0, alt 1, S24_3LE, ISO
// async, capture USB_ENDPOINT_USAGE_IMPLICIT_FB) + quirks.c rate request ----
//
// Left out on purpose:
//   DJM-S11 (2b73:0037): USB_DEVICE (not VENDOR_SPEC) with playback on
//     interface 1 and capture on interface 2, a UAC2 clock (.clock = 1) and a
//     standard mixer on interface 0 - a different driver shape, not a row here.
//   DJM-S7/S5/S3/S1, INTERFACE 2: no kernel entry to take values from.
const Model kModels[] = {
    // "Pioneer DJ DJM-750MK2": 10 out EP 0x01, 12 in EP 0x82, 48 kHz only.
    // Not in snd_usb_set_format_quirk, so no rate request.
    {0x2b73, 0x001b, "Pioneer DJM-750MK2", 0, 1, 0x01, 0x82, 10, 12, {48000, 0, 0}, 1,
     0, 1, DJM_CTLS(k750Mk2Controls)},
    // "Pioneer DJ DJM-750": 8 out EP 0x05, 8 in EP 0x86, 44.1/48/96 kHz.
    // pioneer_djm_set_format_quirk(subs, 0x0086).
    {0x08e4, 0x017f, "Pioneer DJM-750", 0, 1, 0x05, 0x86, 8, 8, {44100, 48000, 96000}, 3,
     0x0086, 1, DJM_CTLS(k750Controls)},
    // "Pioneer DJ DJM-850": 8 out EP 0x05, 8 in EP 0x86, 44.1/48/96 kHz. The
    // kernel marks its endpoints USAGE_DATA, but implicit.c's
    // is_pioneer_implicit_fb keys on vendor-spec class + shared iface/alt, so
    // capture clocks playback as on the 750. set_format_quirk(subs, 0x0086).
    {0x08e4, 0x0163, "Pioneer DJM-850", 0, 1, 0x05, 0x86, 8, 8, {44100, 48000, 96000}, 3,
     0x0086, 1, DJM_CTLS(k850Controls), true},
    // "Pioneer DJ DJM-250MK2": 8 out EP 0x01, 8 in EP 0x82, 48 kHz only. No
    // rate request.
    {0x2b73, 0x0017, "Pioneer DJM-250MK2", 0, 1, 0x01, 0x82, 8, 8, {48000, 0, 0}, 1,
     0, 1, DJM_CTLS(k250Controls)},
    // "Pioneer DJ DJM-450": 8 out EP 0x01, 8 in EP 0x82, 48 kHz only.
    // pioneer_djm_set_format_quirk(subs, 0x0082).
    {0x2b73, 0x0013, "Pioneer DJM-450", 0, 1, 0x01, 0x82, 8, 8, {48000, 0, 0}, 1,
     0x0082, 1, DJM_CTLS(k250Controls)},
    // "Pioneer DJ DJM-900NXS2": 10 out EP 0x01, 12 in EP 0x82, 44.1/48/96.
    // pioneer_djm_set_format_quirk(subs, 0x0082).
    {0x2b73, 0x000a, "Pioneer DJM-900NXS2", 0, 1, 0x01, 0x82, 10, 12, {44100, 48000, 96000}, 3,
     0x0082, 1, DJM_CTLS(kNxs2Controls)},
    // "Pioneer DJ / AlphaTheta DJM-A9": 10 out EP 0x01, 12 in EP 0x82,
    // 44.1/48/96 but no rate request in the kernel - TODO(hardware): which
    // rate it actually runs at; the probe reports the capture packet sizes.
    {0x2b73, 0x003c, "Pioneer DJM-A9", 0, 1, 0x01, 0x82, 10, 12, {44100, 48000, 96000}, 3,
     0, 2, DJM_CTLS(kA9Controls)},
    // "Pioneer DJ DJM-V10": 12 out EP 0x01, 12 in EP 0x82, 44.1/48/96.
    // pioneer_djm_set_format_quirk(subs, 0x0082).
    {0x2b73, 0x0034, "Pioneer DJM-V10", 0, 1, 0x01, 0x82, 12, 12, {44100, 48000, 96000}, 3,
     0x0082, 1, DJM_CTLS(kV10Controls)},
};

#undef DJM_OPTS
#undef DJM_CTLS

bool modelHasRate(const Model& m, unsigned rate) {
    for (int i = 0; i < m.nRates; i++) {
        if (m.rates[i] == rate) return true;
    }
    return false;
}

void appendf(std::string& s, const char* fmt, ...) __attribute__((format(printf, 2, 3)));
void appendf(std::string& s, const char* fmt, ...) {
    char buf[512];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(buf, sizeof(buf), fmt, ap);
    va_end(ap);
    s += buf;
}

const char* xferName(uint8_t attr) {
    switch (attr & 0x03) {
        case 0: return "control";
        case 1: return "iso";
        case 2: return "bulk";
        default: return "interrupt";
    }
}

const char* syncName(uint8_t attr) {
    switch ((attr >> 2) & 0x03) {
        case 0: return "none";
        case 1: return "async";
        case 2: return "adaptive";
        default: return "sync";
    }
}

const char* usageName(uint8_t attr) {
    switch ((attr >> 4) & 0x03) {
        case 0: return "data";
        case 1: return "feedback";
        case 2: return "implicit-fb data";
        default: return "reserved";
    }
}

}  // namespace

const Model* models(size_t* count) {
    if (count) *count = sizeof(kModels) / sizeof(kModels[0]);
    return kModels;
}

const Model* findModel(uint16_t vid, uint16_t pid) {
    for (const Model& m : kModels) {
        if (m.vid == vid && m.pid == pid) return &m;
    }
    return nullptr;
}

const Control* findControl(const Model& m, uint16_t wIndex, uint8_t pairNumber) {
    for (int i = 0; i < m.nControls; i++) {
        const Control& c = m.controls[i];
        if (c.wIndex != wIndex || c.nOptions == 0) continue;
        if ((c.options[0] >> 8) == pairNumber) return &c;
    }
    return nullptr;
}

bool controlHasOption(const Control& c, uint16_t wValue) {
    for (int i = 0; i < c.nOptions; i++) {
        if (c.options[i] == wValue) return true;
    }
    return false;
}

unsigned chooseRate(const Model& m, unsigned wanted) {
    if (m.rateRequestEp != 0 && modelHasRate(m, wanted)) return wanted;
    if (modelHasRate(m, 48000)) return 48000;
    return m.rates[0];
}

int routingRequests(const Model& m, const int* inPairs, const int* outPairs, int nDecks,
                    bool lineInputs, Request* out, int maxOut) {
    int n = 0;
    auto push = [&](uint16_t wIndex, uint16_t wValue, int deck) {
        if (n < maxOut) out[n++] = Request{wIndex, wValue, deck};
    };

    for (int i = 0; i < m.nControls; i++) {
        push(m.controls[i].wIndex, m.controls[i].defaultValue, -1);
    }

    const uint8_t lineCode = m.swapLineCodes ? kCapCdLine : kCapLine;
    const uint8_t cdCode = m.swapLineCodes ? kCapLine : kCapCdLine;
    const uint8_t phonoFirst[] = {kCapPhono, lineCode, cdCode};
    const uint8_t lineFirst[] = {lineCode, cdCode, kCapPhono};
    const uint8_t* prefs = lineInputs ? lineFirst : phonoFirst;

    for (int d = 0; d < nDecks; d++) {
        const int inPair = inPairs ? inPairs[d] : d;
        const int outPair = outPairs ? outPairs[d] : d;
        if (inPair < 0 || inPair > 254) continue;
        const int capPairNo = inPair + 1;
        const int channel = capPairNo - m.firstChannelPair;  // 0 = mixer CH1
        if (channel < 0) continue;  // e.g. the A9's master pair

        if (const Control* c = findControl(m, kWIndexCapture, static_cast<uint8_t>(capPairNo))) {
            for (int k = 0; k < 3; k++) {
                const uint16_t v = static_cast<uint16_t>((capPairNo << 8) | prefs[k]);
                if (controlHasOption(*c, v)) {
                    push(kWIndexCapture, v, d);
                    break;
                }
            }
        }

        if (outPair < 0 || outPair > 254 || channel > 1) continue;
        const int pbPairNo = outPair + 1;
        if (const Control* c = findControl(m, kWIndexPlayback, static_cast<uint8_t>(pbPairNo))) {
            const uint8_t dest = channel == 0 ? kPbCh1 : kPbCh2;
            const uint16_t v = static_cast<uint16_t>((pbPairNo << 8) | dest);
            if (controlHasOption(*c, v)) push(kWIndexPlayback, v, d);
        }
    }
    return n;
}

bool findEndpoints(const uint8_t* desc, size_t len, uint8_t iface, uint8_t alt,
                   EndpointInfo* eps, int maxEps, int* nEps, uint8_t* ifaceClass) {
    if (nEps) *nEps = 0;
    bool inTarget = false, found = false;
    size_t i = 0;
    while (i + 2 <= len) {
        const uint8_t bLength = desc[i];
        const uint8_t type = desc[i + 1];
        if (bLength < 2 || i + bLength > len) break;
        if (type == 4 && bLength >= 9) {  // interface
            inTarget = desc[i + 2] == iface && desc[i + 3] == alt;
            if (inTarget) {
                found = true;
                if (ifaceClass) *ifaceClass = desc[i + 5];
            }
        } else if (type == 2) {  // a new configuration ends the previous one
            inTarget = false;
        } else if (type == 5 && bLength >= 7 && inTarget) {  // endpoint
            if (nEps && *nEps < maxEps) {
                EndpointInfo& e = eps[*nEps];
                e.address = desc[i + 2];
                e.attributes = desc[i + 3];
                e.rawMaxPacket = static_cast<uint16_t>(desc[i + 4] | (desc[i + 5] << 8));
                e.interval = desc[i + 6];
                (*nEps)++;
            }
        }
        i += bLength;
    }
    return found;
}

std::string describeDescriptors(const uint8_t* d, size_t len) {
    std::string s;
    size_t i = 0;
    while (i + 2 <= len) {
        const uint8_t bLength = d[i];
        const uint8_t type = d[i + 1];
        if (bLength < 2 || i + bLength > len) {
            appendf(s, "  !! malformed descriptor at offset %u (bLength %u)\n",
                    static_cast<unsigned>(i), bLength);
            break;
        }
        const uint8_t* p = d + i;
        if (type == 1 && bLength >= 18) {
            appendf(s,
                    "DEVICE bcdUSB %x.%02x class %02x/%02x/%02x ep0 %u vid %04x pid %04x "
                    "bcdDevice %x.%02x configs %u\n",
                    p[3], p[2], p[4], p[5], p[6], p[7], p[8] | (p[9] << 8), p[10] | (p[11] << 8),
                    p[13], p[12], p[17]);
        } else if (type == 2 && bLength >= 9) {
            appendf(s, "CONFIG %u total %u bytes, %u interfaces, attr %02x, %u mA\n", p[5],
                    p[2] | (p[3] << 8), p[4], p[7], p[8] * 2u);
        } else if (type == 4 && bLength >= 9) {
            appendf(s, "  INTERFACE %u alt %u: %u endpoints, class %02x/%02x/%02x\n", p[2], p[3],
                    p[4], p[5], p[6], p[7]);
        } else if (type == 5 && bLength >= 7) {
            const uint16_t mp = static_cast<uint16_t>(p[4] | (p[5] << 8));
            EndpointInfo e;
            e.rawMaxPacket = mp;
            appendf(s,
                    "    ENDPOINT 0x%02x %s %s sync %s usage %s, wMaxPacketSize 0x%04x "
                    "(%d bytes), bInterval %u\n",
                    p[2], (p[2] & 0x80) ? "IN" : "OUT", xferName(p[3]), syncName(p[3]),
                    usageName(p[3]), mp, e.maxPacketBytes(), p[6]);
        } else if (type == 11 && bLength >= 8) {
            appendf(s, "  IAD first iface %u count %u class %02x/%02x/%02x\n", p[2], p[3], p[4],
                    p[5], p[6]);
        } else {
            appendf(s, "    type 0x%02x len %u:", type, bLength);
            for (int k = 2; k < bLength; k++) appendf(s, " %02x", p[k]);
            s += "\n";
        }
        i += bLength;
    }
    return s;
}

}  // namespace djm
}  // namespace tt

#ifdef __ANDROID__

#include <android/log.h>
#include <errno.h>
#include <poll.h>
#include <pthread.h>
#include <sys/ioctl.h>
#include <sys/resource.h>
#include <unistd.h>

#include <algorithm>
#include <cstdarg>
#include <ctime>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "TurnTablet", __VA_ARGS__)

namespace tt {

using djm::EndpointInfo;

PioneerDjmDevice::PioneerDjmDevice(int fd, uint16_t vid, uint16_t pid, unsigned sampleRate)
    : fd_(fd), vid_(vid), pid_(pid), wantedRate_(sampleRate), sampleRate_(sampleRate) {}

PioneerDjmDevice::~PioneerDjmDevice() {
    stop();
    if (claimed_ && fd_ >= 0 && model_) {
        // Back to the zero-bandwidth alt setting, as the kernel does on close.
        usbdevfs_setinterface si{};
        si.interface = model_->iface;
        si.altsetting = 0;
        ioctl(fd_, USBDEVFS_SETINTERFACE, &si);
        unsigned int iface = model_->iface;
        ioctl(fd_, USBDEVFS_RELEASEINTERFACE, &iface);
        claimed_ = false;
    }
}

void PioneerDjmDevice::setRouting(const int* inPairs, const int* outPairs, int nDecks,
                                  bool lineInputs) {
    nDecks_ = std::max(0, std::min(nDecks, kMaxDecks));
    for (int d = 0; d < nDecks_; d++) {
        inPairs_[d] = inPairs ? inPairs[d] : d;
        outPairs_[d] = outPairs ? outPairs[d] : d;
    }
    lineInputs_ = lineInputs;
}

void PioneerDjmDevice::setBufferFrames(unsigned frames) {
    primeFrames_ = std::max(64u, std::min(frames, kMaxBufferFrames));
}

void PioneerDjmDevice::setBlockFrames(unsigned frames) {
    blockFrames_ = std::max(16u, std::min(frames, kMaxBlockFrames));
}

const char* PioneerDjmDevice::lastError() const {
    const char* s = streamError_.load();
    return s ? s : error_.c_str();
}

void PioneerDjmDevice::note(const char* fmt, ...) {
    char buf[512];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(buf, sizeof(buf), fmt, ap);
    va_end(ap);
    log_ += buf;
    log_ += '\n';
    LOGI("djm: %s", buf);
}

int PioneerDjmDevice::control(uint8_t requestType, uint8_t request, uint16_t wValue,
                              uint16_t wIndex, uint8_t* data, uint16_t len) {
    usbdevfs_ctrltransfer ct{};
    ct.bRequestType = requestType;
    ct.bRequest = request;
    ct.wValue = wValue;
    ct.wIndex = wIndex;
    ct.wLength = len;
    ct.timeout = 1000;
    ct.data = data;
    const int r = ioctl(fd_, USBDEVFS_CONTROL, &ct);
    return r < 0 ? -errno : r;
}

int PioneerDjmDevice::sendRouting(bool logIt) {
    djm::Request reqs[64];
    const int nReq = djm::routingRequests(*model_, inPairs_, outPairs_, nDecks_, lineInputs_,
                                          reqs, 64);
    int failed = 0;
    for (int i = 0; i < nReq; i++) {
        // USB_REQ_SET_FEATURE (3), USB_DIR_OUT | USB_TYPE_VENDOR | USB_RECIP_DEVICE.
        const int r = control(0x40, 0x03, reqs[i].wValue, reqs[i].wIndex, nullptr, 0);
        if (r < 0) failed++;
        if (!logIt) continue;
        const char* what = reqs[i].wIndex == djm::kWIndexCapture         ? "capture"
                           : reqs[i].wIndex == djm::kWIndexPlayback      ? "playback"
                           : reqs[i].wIndex == djm::kWIndexCaptureLevel ? "capture level"
                                                                         : "?";
        if (reqs[i].deck < 0) {
            note("SET_FEATURE wIndex 0x%04x wValue 0x%04x (%s, kernel default) -> %s",
                 reqs[i].wIndex, reqs[i].wValue, what, r < 0 ? strerror(-r) : "ok");
        } else {
            note("SET_FEATURE wIndex 0x%04x wValue 0x%04x (deck %d %s) -> %s", reqs[i].wIndex,
                 reqs[i].wValue, reqs[i].deck + 1, what, r < 0 ? strerror(-r) : "ok");
        }
    }
    if (logIt) note("routing: %d requests, %d failed", nReq, failed);
    return failed;
}

// Called from the JNI thread while streaming: control transfers on EP0 only,
// the streaming thread is untouched. Not logged (log_ is not thread-safe).
bool PioneerDjmDevice::reroute(const int* inPairs, const int* outPairs, int nDecks,
                               bool lineInputs) {
    if (!model_ || fd_ < 0) return false;
    setRouting(inPairs, outPairs, nDecks, lineInputs);
    return sendRouting(false) == 0;
}

bool PioneerDjmDevice::open() {
    log_.clear();
    if (fd_ < 0) {
        error_ = "invalid USB file descriptor";
        return false;
    }
    note("device %04x:%04x", vid_, pid_);
    model_ = djm::findModel(vid_, pid_);
    if (!model_) {
        error_ = "not a Pioneer mixer this driver has a table entry for";
        note("%s", error_.c_str());
        return false;
    }
    note("table: %s - iface %u alt %u, playback EP 0x%02x %u ch, capture EP 0x%02x %u ch",
         model_->name, model_->iface, model_->altsetting, model_->epOut, model_->outChannels,
         model_->epIn, model_->inChannels);

    // ---- descriptors: confirm the table and learn the packet geometry ----
    std::vector<uint8_t> desc(65536);
    lseek(fd_, 0, SEEK_SET);
    const ssize_t got = read(fd_, desc.data(), desc.size());
    if (got <= 0) {
        error_ = std::string("could not read USB descriptors: ") + strerror(errno);
        note("%s", error_.c_str());
        return false;
    }
    EndpointInfo eps[8];
    int nEps = 0;
    uint8_t ifaceClass = 0;
    if (!djm::findEndpoints(desc.data(), static_cast<size_t>(got), model_->iface,
                            model_->altsetting, eps, 8, &nEps, &ifaceClass)) {
        error_ = "descriptors have no interface " + std::to_string(model_->iface) + " alt " +
                 std::to_string(model_->altsetting);
        note("%s", error_.c_str());
        return false;
    }
    note("descriptors: interface class 0x%02x (expect ff), %d endpoints", ifaceClass, nEps);
    const EndpointInfo* epOut = nullptr;
    const EndpointInfo* epIn = nullptr;
    for (int i = 0; i < nEps; i++) {
        note("  EP 0x%02x %s attr 0x%02x wMaxPacketSize 0x%04x (%d bytes) bInterval %u",
             eps[i].address, eps[i].isIn() ? "IN" : "OUT", eps[i].attributes,
             eps[i].rawMaxPacket, eps[i].maxPacketBytes(), eps[i].interval);
        if (eps[i].address == model_->epOut && eps[i].isIso()) epOut = &eps[i];
        if (eps[i].address == model_->epIn && eps[i].isIso()) epIn = &eps[i];
    }
    if (!epOut || !epIn) {
        char buf[160];
        snprintf(buf, sizeof(buf),
                 "descriptors do not match the table: iso EP 0x%02x %s, iso EP 0x%02x %s",
                 model_->epOut, epOut ? "found" : "MISSING", model_->epIn,
                 epIn ? "found" : "MISSING");
        error_ = buf;
        note("%s", buf);
        return false;
    }
    inMaxPacket_ = epIn->maxPacketBytes();
    outMaxPacket_ = epOut->maxPacketBytes();
    inFrameBytes_ = djm::kBytesPerSample * model_->inChannels;
    outFrameBytes_ = djm::kBytesPerSample * model_->outChannels;
    if (inMaxPacket_ < inFrameBytes_ || outMaxPacket_ < outFrameBytes_) {
        error_ = "endpoint packets are smaller than one frame";
        note("%s", error_.c_str());
        return false;
    }

    speed_ = ioctl(fd_, USBDEVFS_GET_SPEED);
    // enum usb_device_speed: 1 low, 2 full, 3 high, 4 wireless, 5 super, 6 super+.
    const bool highSpeed = speed_ >= 3;
    const int interval = std::max(1, std::min<int>(epIn->interval, 16));
    int pps = (highSpeed ? 8000 : 1000) >> (interval - 1);
    if (pps < 1) pps = 1;
    note("bus speed %d (%s), capture serviced %d times/s", speed_,
         speed_ < 0 ? "ioctl failed, assuming full" : (highSpeed ? "high+" : "full/low"), pps);

    sampleRate_ = djm::chooseRate(*model_, wantedRate_);
    if (sampleRate_ != wantedRate_) note("rate %u Hz requested, using %u Hz", wantedRate_, sampleRate_);
    nominalFramesPerPacket_ = std::max(1, static_cast<int>(sampleRate_) / pps);
    note("nominal %d frames/packet: capture %d bytes (max %d), playback %d bytes (max %d)",
         nominalFramesPerPacket_, nominalFramesPerPacket_ * inFrameBytes_, inMaxPacket_,
         nominalFramesPerPacket_ * outFrameBytes_, outMaxPacket_);
    if ((nominalFramesPerPacket_ + 1) * outFrameBytes_ > outMaxPacket_) {
        note("WARNING: playback wMaxPacketSize leaves no room for a +1 frame packet");
    }

    // ---- claim, detaching a kernel driver if one is bound ----
    unsigned int ifno = model_->iface;
    if (ioctl(fd_, USBDEVFS_CLAIMINTERFACE, &ifno) < 0) {
        const int e = errno;
        note("claim interface %u: %s", ifno, strerror(e));
        if (e != EBUSY) {
            error_ = std::string("could not claim interface: ") + strerror(e);
            return false;
        }
        usbdevfs_ioctl cmd{};
        cmd.ifno = static_cast<int>(ifno);
        cmd.ioctl_code = USBDEVFS_DISCONNECT;
        cmd.data = nullptr;
        const int dr = ioctl(fd_, USBDEVFS_IOCTL, &cmd);
        note("detach kernel driver: %s", dr < 0 ? strerror(errno) : "ok");
        if (ioctl(fd_, USBDEVFS_CLAIMINTERFACE, &ifno) < 0) {
            error_ = std::string("could not claim interface after detach: ") + strerror(errno);
            note("%s", error_.c_str());
            return false;
        }
    }
    claimed_ = true;
    note("claimed interface %u", ifno);

    usbdevfs_setinterface si{};
    si.interface = model_->iface;
    si.altsetting = model_->altsetting;
    if (ioctl(fd_, USBDEVFS_SETINTERFACE, &si) < 0) {
        error_ = "could not select alt setting " + std::to_string(model_->altsetting) + ": " +
                 strerror(errno);
        note("%s", error_.c_str());
        return false;
    }
    note("alt setting %u selected", model_->altsetting);

    // ---- sample rate: pioneer_djm_set_format_quirk ----
    if (model_->rateRequestEp != 0) {
        uint8_t sr[3] = {static_cast<uint8_t>(sampleRate_ & 0xff),
                         static_cast<uint8_t>((sampleRate_ >> 8) & 0xff),
                         static_cast<uint8_t>((sampleRate_ >> 16) & 0xff)};
        // bRequest 0x01 SET_CUR, bmRequestType 0x22 (class, endpoint),
        // wValue 0x0100 sampling frequency, 3-byte little-endian rate.
        const int r = control(0x22, 0x01, 0x0100, model_->rateRequestEp, sr, 3);
        note("rate request SET_CUR %u Hz to EP 0x%02x -> %s", sampleRate_,
             model_->rateRequestEp, r < 0 ? strerror(-r) : "ok");
    } else {
        note("no rate request (the kernel sends none for this model); expecting %u Hz",
             sampleRate_);
    }

    // ---- routing: snd_djm_controls_update ----
    sendRouting(true);

    name_ = std::string(model_->name) + " (" + std::to_string(model_->inChannels) + " in / " +
            std::to_string(model_->outChannels) + " out)";
    return true;
}

void PioneerDjmDevice::initUrb(UrbSlot& slot, bool isInput) {
    const int maxp = isInput ? inMaxPacket_ : outMaxPacket_;
    const size_t hdr = sizeof(usbdevfs_urb) + kPacketsPerUrb * sizeof(usbdevfs_iso_packet_desc);
    slot.mem.assign(hdr, 0);
    slot.buffer.assign(static_cast<size_t>(kPacketsPerUrb) * maxp, 0);
    slot.isInput = isInput;
    slot.active = false;

    usbdevfs_urb* u = slot.urb();
    u->type = USBDEVFS_URB_TYPE_ISO;
    u->endpoint = isInput ? model_->epIn : model_->epOut;
    u->flags = USBDEVFS_URB_ISO_ASAP;
    u->buffer = slot.buffer.data();
    u->buffer_length = static_cast<int>(slot.buffer.size());
    u->number_of_packets = kPacketsPerUrb;
    u->usercontext = &slot;
    for (int f = 0; f < kPacketsPerUrb; f++) {
        u->iso_frame_desc[f].length = static_cast<unsigned>(maxp);
        u->iso_frame_desc[f].actual_length = 0;
        u->iso_frame_desc[f].status = 0;
    }
}

bool PioneerDjmDevice::submit(UrbSlot& slot) {
    if (ioctl(fd_, USBDEVFS_SUBMITURB, slot.urb()) < 0) return false;
    slot.active = true;
    if (!slot.isInput) {
        outInFlight_++;
        if (outInFlight_ > outFlightMax_.load(std::memory_order_relaxed)) {
            outFlightMax_.store(outInFlight_, std::memory_order_relaxed);
        }
    }
    return true;
}

bool PioneerDjmDevice::start(AudioCallback* cb) {
    if (running_.load()) return true;
    if (!model_ || !claimed_) {
        error_ = "device not opened";
        return false;
    }
    cb_ = cb;
    const unsigned nIn = model_->inChannels;
    const unsigned nOut = model_->outChannels;

    inFifo_.assign(8192 * nIn, 0.0f);
    inFill_ = 0;
    blockIn_.assign(kMaxBlockFrames * nIn, 0.0f);
    blockOut_.assign(kMaxBlockFrames * nOut, 0.0f);
    // S24_3LE silence is all-zero bytes, so priming the cushion is just
    // advancing the head over a zeroed ring.
    outRing_.assign(static_cast<size_t>(kRingFrames) * outFrameBytes_, 0);
    outTail_ = 0;
    outHead_ = primeFrames_;

    inUrbs_.resize(kNUrbs);
    outUrbs_.resize(kNUrbs);
    for (int i = 0; i < kNUrbs; i++) {
        initUrb(inUrbs_[i], true);
        initUrb(outUrbs_[i], false);
    }

    for (auto* a : {&framesIn_, &framesOut_, &underruns_, &urbErrors_, &partialPackets_,
                    &clampedPackets_, &inputOverflow_, &noFreeOutUrb_, &outPktErrors_,
                    &outShortPkts_, &maxProcessUs_, &lateBlocks_, &totalBlocks_, &inDone_,
                    &outDone_, &outStarved_}) {
        a->store(0);
    }
    pktMinFrames_.store(0);
    pktMaxFrames_.store(0);
    outFlightMin_.store(9999);
    outFlightMax_.store(0);
    outInFlight_ = 0;
    streamError_.store(nullptr);

    // A stream that stopped itself leaves a joinable thread; assigning over
    // it would terminate the process.
    if (thread_.joinable()) thread_.join();
    running_.store(true);
    thread_ = std::thread(&PioneerDjmDevice::streamThread, this);
    return true;
}

void PioneerDjmDevice::stop() {
    // The thread may already have stopped itself (device unplugged), so join
    // whenever it is joinable, not only when this call flipped running_.
    running_.store(false);
    if (thread_.joinable()) thread_.join();
}

void PioneerDjmDevice::decodeInput(const uint8_t* buf, int frames) {
    const unsigned nIn = model_->inChannels;
    const size_t capFrames = inFifo_.size() / nIn;
    int n = frames;
    if (inFill_ + static_cast<size_t>(n) > capFrames) {
        n = static_cast<int>(capFrames - inFill_);
        inputOverflow_.fetch_add(static_cast<unsigned>(frames - n), std::memory_order_relaxed);
    }
    if (n > 0) {
        djm::unpackFrames(buf, n, static_cast<int>(nIn), &inFifo_[inFill_ * nIn]);
        inFill_ += static_cast<size_t>(n);
    }
    framesIn_.fetch_add(static_cast<unsigned>(frames), std::memory_order_relaxed);
}

void PioneerDjmDevice::encodeOutput(uint8_t* buf, int frames) {
    const size_t mask = kRingFrames - 1;
    unsigned short_ = 0;
    for (int i = 0; i < frames; i++) {
        uint8_t* dst = buf + static_cast<size_t>(i) * outFrameBytes_;
        if (outHead_ != outTail_) {
            std::memcpy(dst, &outRing_[(outTail_ & mask) * outFrameBytes_], outFrameBytes_);
            outTail_++;
        } else {
            std::memset(dst, 0, outFrameBytes_);
            short_++;
        }
    }
    framesOut_.fetch_add(static_cast<unsigned>(frames), std::memory_order_relaxed);
    if (short_) underruns_.fetch_add(short_, std::memory_order_relaxed);
}

void PioneerDjmDevice::pump() {
    const unsigned nIn = model_->inChannels;
    const unsigned nOut = model_->outChannels;
    const size_t mask = kRingFrames - 1;

    while (inFill_ >= blockFrames_) {
        if (kRingFrames - (outHead_ - outTail_) < blockFrames_) break;

        std::memcpy(blockIn_.data(), inFifo_.data(), sizeof(float) * blockFrames_ * nIn);
        std::fill(blockOut_.begin(), blockOut_.begin() + blockFrames_ * nOut, 0.0f);

        timespec t0{}, t1{};
        clock_gettime(CLOCK_MONOTONIC, &t0);
        cb_->process(blockIn_.data(), nIn, blockOut_.data(), nOut, blockFrames_);
        clock_gettime(CLOCK_MONOTONIC, &t1);
        const unsigned us = static_cast<unsigned>((t1.tv_sec - t0.tv_sec) * 1000000ll +
                                                  (t1.tv_nsec - t0.tv_nsec) / 1000);
        if (us > maxProcessUs_.load(std::memory_order_relaxed)) {
            maxProcessUs_.store(us, std::memory_order_relaxed);
        }
        totalBlocks_.fetch_add(1, std::memory_order_relaxed);
        if (static_cast<unsigned long long>(us) * sampleRate_ >
            static_cast<unsigned long long>(blockFrames_) * 1000000ull) {
            lateBlocks_.fetch_add(1, std::memory_order_relaxed);
        }

        for (unsigned f = 0; f < blockFrames_; f++) {
            djm::packFrames(&blockOut_[f * nOut], 1, static_cast<int>(nOut),
                            &outRing_[(outHead_ & mask) * outFrameBytes_]);
            outHead_++;
        }

        const size_t remaining = inFill_ - blockFrames_;
        if (remaining > 0) {
            std::memmove(inFifo_.data(), inFifo_.data() + blockFrames_ * nIn,
                         sizeof(float) * remaining * nIn);
        }
        inFill_ = remaining;
    }
}

void PioneerDjmDevice::streamThread() {
    // Same best-effort priority as the caiaq thread. The result is stored,
    // not logged: nothing on this thread may log.
    setpriority(PRIO_PROCESS, 0, -19);
    {
        sched_param sp{};
        sp.sched_priority = 2;
        schedResult_.store(pthread_setschedparam(pthread_self(), SCHED_FIFO, &sp));
    }

    for (int i = 0; i < kNUrbs; i++) {
        if (!submit(inUrbs_[i])) {
            streamError_.store("could not start isochronous capture");
            running_.store(false);
            break;
        }
    }

    // Prime the OUT queue with silence at the nominal packet size, as the
    // caiaq driver does with framed silence: an empty iso queue transmits
    // nothing and the mixer repeats or holds.
    if (running_.load()) {
        const int frames =
            std::min(nominalFramesPerPacket_, outMaxPacket_ / std::max(1, outFrameBytes_));
        const int len = frames * outFrameBytes_;
        for (int k = 0; k < outQueueDepth_ && k < kNUrbs; k++) {
            UrbSlot& slot = outUrbs_[k];
            usbdevfs_urb* u = slot.urb();
            std::memset(slot.buffer.data(), 0, static_cast<size_t>(len) * kPacketsPerUrb);
            for (int f = 0; f < kPacketsPerUrb; f++) {
                u->iso_frame_desc[f].length = static_cast<unsigned>(len);
                u->iso_frame_desc[f].actual_length = 0;
                u->iso_frame_desc[f].status = 0;
            }
            u->number_of_packets = kPacketsPerUrb;
            u->buffer_length = len * kPacketsPerUrb;
            if (!submit(slot)) break;
        }
    }

    while (running_.load()) {
        pollfd pfd{};
        pfd.fd = fd_;
        pfd.events = POLLOUT | POLLERR | POLLHUP;
        const int pr = poll(&pfd, 1, 50);
        if (pr < 0 && errno != EINTR) break;
        if (pfd.revents & (POLLERR | POLLHUP)) {
            streamError_.store("USB device went away");
            break;
        }

        for (;;) {
            usbdevfs_urb* done = nullptr;
            if (ioctl(fd_, USBDEVFS_REAPURBNDELAY, &done) < 0) {
                if (errno == EAGAIN) break;
                if (errno == EINTR) continue;
                streamError_.store("USB reap failed; stream stopped");
                running_.store(false);
                break;
            }
            if (!done) break;
            UrbSlot* slot = static_cast<UrbSlot*>(done->usercontext);
            if (!slot) continue;
            slot->active = false;

            if (!slot->isInput) {
                for (int f = 0; f < done->number_of_packets; f++) {
                    const usbdevfs_iso_packet_desc& d = done->iso_frame_desc[f];
                    if (d.status != 0) {
                        outPktErrors_.fetch_add(1, std::memory_order_relaxed);
                    } else if (d.actual_length != d.length) {
                        outShortPkts_.fetch_add(1, std::memory_order_relaxed);
                    }
                }
                outDone_.fetch_add(1, std::memory_order_relaxed);
                outInFlight_--;
                if (outInFlight_ < outFlightMin_.load(std::memory_order_relaxed)) {
                    outFlightMin_.store(outInFlight_, std::memory_order_relaxed);
                }
                if (outInFlight_ <= 0) outStarved_.fetch_add(1, std::memory_order_relaxed);
                continue;
            }

            // Capture: decode every packet, then render.
            int frames[kPacketsPerUrb];
            int nonEmpty = 0;
            for (int f = 0; f < kPacketsPerUrb; f++) {
                frames[f] = 0;
                const usbdevfs_iso_packet_desc& d = done->iso_frame_desc[f];
                if (d.status != 0) {
                    urbErrors_.fetch_add(1, std::memory_order_relaxed);
                    continue;
                }
                const int len = static_cast<int>(d.actual_length);
                if (len <= 0) continue;
                if (len % inFrameBytes_ != 0) {
                    partialPackets_.fetch_add(1, std::memory_order_relaxed);
                }
                const int nf = len / inFrameBytes_;
                const int lo = pktMinFrames_.load(std::memory_order_relaxed);
                if (lo == 0 || nf < lo) pktMinFrames_.store(nf, std::memory_order_relaxed);
                if (nf > pktMaxFrames_.load(std::memory_order_relaxed)) {
                    pktMaxFrames_.store(nf, std::memory_order_relaxed);
                }
                // usbdevfs lays iso packets out at their requested lengths.
                decodeInput(slot->buffer.data() + static_cast<size_t>(f) * inMaxPacket_, nf);
                frames[f] = nf;
                nonEmpty++;
            }
            inDone_.fetch_add(1, std::memory_order_relaxed);

            pump();

            // Implicit feedback: mirror this capture URB's packet layout slot
            // for slot, empty slots included, at the playback frame size -
            // the caiaq mirror scheme with the byte count rescaled.
            if (nonEmpty > 0) {
                UrbSlot* freeOut = nullptr;
                for (int i = 0; i < kNUrbs; i++) {
                    if (!outUrbs_[i].active) {
                        freeOut = &outUrbs_[i];
                        break;
                    }
                }
                if (!freeOut) {
                    noFreeOutUrb_.fetch_add(1, std::memory_order_relaxed);
                } else {
                    usbdevfs_urb* ou = freeOut->urb();
                    int offset = 0;
                    for (int f = 0; f < kPacketsPerUrb; f++) {
                        int nf = frames[f];
                        if (nf * outFrameBytes_ > outMaxPacket_) {
                            nf = outMaxPacket_ / outFrameBytes_;
                            clampedPackets_.fetch_add(1, std::memory_order_relaxed);
                        }
                        const int len = nf * outFrameBytes_;
                        ou->iso_frame_desc[f].length = static_cast<unsigned>(len);
                        ou->iso_frame_desc[f].actual_length = 0;
                        ou->iso_frame_desc[f].status = 0;
                        if (nf > 0) {
                            encodeOutput(freeOut->buffer.data() + offset, nf);
                            offset += len;
                        }
                    }
                    ou->number_of_packets = kPacketsPerUrb;
                    ou->buffer_length = offset;
                    submit(*freeOut);
                }
            }

            for (int f = 0; f < kPacketsPerUrb; f++) {
                done->iso_frame_desc[f].length = static_cast<unsigned>(inMaxPacket_);
                done->iso_frame_desc[f].actual_length = 0;
                done->iso_frame_desc[f].status = 0;
            }
            done->number_of_packets = kPacketsPerUrb;
            done->buffer_length = kPacketsPerUrb * inMaxPacket_;
            if (running_.load()) submit(*slot);
        }
    }

    for (int i = 0; i < kNUrbs; i++) {
        if (inUrbs_[i].active) ioctl(fd_, USBDEVFS_DISCARDURB, inUrbs_[i].urb());
        if (outUrbs_[i].active) ioctl(fd_, USBDEVFS_DISCARDURB, outUrbs_[i].urb());
    }
    for (int drained = 0; drained < kNUrbs * 2; drained++) {
        usbdevfs_urb* done = nullptr;
        if (ioctl(fd_, USBDEVFS_REAPURBNDELAY, &done) < 0) break;
    }
    running_.store(false);
}

std::string PioneerDjmDevice::diagnostics() const {
    const unsigned out = framesOut_.load();
    const unsigned under = underruns_.load();
    const int sched = schedResult_.load();
    char buf[1024];
    snprintf(buf, sizeof(buf),
             "%s | %u Hz | speed %d | thread %s\n"
             "capture %u ch, max packet %d B | playback %u ch, max packet %d B\n"
             "capture packet %d-%d frames (nominal %d) | partial %u | urb errors %u\n"
             "frames in %u / out %u, %u underran (%.2f%%) | in overflow %u\n"
             "out ring %u frames (primed %u) | out queue depth now %d min %d max %d "
             "starved %u\n"
             "urbs in %u out %u | no free out urb %u | out pkt err %u short %u clamped %u\n"
             "engine worst %u us, late %u of %u blocks (block %u)",
             name_.c_str(), sampleRate_, speed_,
             sched == 0 ? "SCHED_FIFO" : (sched < 0 ? "not started" : "nice -19"),
             model_ ? model_->inChannels : 0u, inMaxPacket_, model_ ? model_->outChannels : 0u,
             outMaxPacket_, pktMinFrames_.load(), pktMaxFrames_.load(), nominalFramesPerPacket_,
             partialPackets_.load(), urbErrors_.load(), framesIn_.load(), out, under,
             out ? 100.0 * under / out : 0.0, inputOverflow_.load(),
             static_cast<unsigned>(outHead_ - outTail_), primeFrames_, outInFlight_,
             outFlightMin_.load(), outFlightMax_.load(), outStarved_.load(), inDone_.load(),
             outDone_.load(), noFreeOutUrb_.load(), outPktErrors_.load(), outShortPkts_.load(),
             clampedPackets_.load(), maxProcessUs_.load(), lateBlocks_.load(),
             totalBlocks_.load(), blockFrames_);
    return std::string(buf);
}

namespace {

// Renders silence: the probe's trial stream exercises the USB path only.
class SilentCallback : public AudioCallback {
public:
    void process(const float*, unsigned, float* out, unsigned outChannels,
                 unsigned frames) override {
        std::memset(out, 0, sizeof(float) * outChannels * frames);
    }
};

}  // namespace

std::string usbProbeReport(int fd, uint16_t vid, uint16_t pid, bool trialStream,
                           const int* inPairs, const int* outPairs, int nDecks,
                           bool lineInputs) {
    std::string r;
    char line[256];

    std::vector<uint8_t> desc(65536);
    lseek(fd, 0, SEEK_SET);
    const ssize_t got = read(fd, desc.data(), desc.size());
    if (got <= 0) {
        snprintf(line, sizeof(line), "descriptors: read failed: %s\n", strerror(errno));
        r += line;
    } else {
        snprintf(line, sizeof(line), "--- raw descriptors, %zd bytes ---\n", got);
        r += line;
        for (ssize_t i = 0; i < got; i += 16) {
            int n = snprintf(line, sizeof(line), "%04zx:", i);
            for (ssize_t k = i; k < got && k < i + 16; k++) {
                n += snprintf(line + n, sizeof(line) - n, " %02x", desc[k]);
            }
            r += line;
            r += '\n';
        }
        r += "--- decoded ---\n";
        r += djm::describeDescriptors(desc.data(), static_cast<size_t>(got));
    }
    snprintf(line, sizeof(line), "bus speed (USBDEVFS_GET_SPEED): %d\n",
             ioctl(fd, USBDEVFS_GET_SPEED));
    r += line;

    const djm::Model* m = djm::findModel(vid, pid);
    if (!m) {
        snprintf(line, sizeof(line),
                 "--- table: no Pioneer entry for %04x:%04x; the descriptors above are what "
                 "adding one needs ---\n",
                 vid, pid);
        r += line;
        return r;
    }
    snprintf(line, sizeof(line),
             "--- table: %s, iface %u alt %u, playback EP 0x%02x %u ch, capture EP 0x%02x %u ch, "
             "rate request EP 0x%02x, CH1 on capture pair %u ---\n",
             m->name, m->iface, m->altsetting, m->epOut, m->outChannels, m->epIn,
             m->inChannels, m->rateRequestEp, m->firstChannelPair);
    r += line;
    for (int i = 0; i < m->nControls; i++) {
        const djm::Control& c = m->controls[i];
        int n = snprintf(line, sizeof(line), "  %s (wIndex 0x%04x, default 0x%04x):", c.name,
                         c.wIndex, c.defaultValue);
        for (int k = 0; k < c.nOptions && n < static_cast<int>(sizeof(line)) - 8; k++) {
            n += snprintf(line + n, sizeof(line) - n, " %04x", c.options[k]);
        }
        r += line;
        r += '\n';
    }

    if (!trialStream) {
        r += "--- trial stream skipped: this device is the one streaming now ---\n";
        return r;
    }

    PioneerDjmDevice dev(fd, vid, pid, 48000);
    dev.setRouting(inPairs, outPairs, nDecks, lineInputs);
    const bool ok = dev.open();
    r += "--- open ---\n";
    r += dev.openLog();
    if (!ok) {
        r += std::string("open FAILED: ") + dev.lastError() + "\n";
        return r;
    }
    SilentCallback silent;
    if (!dev.start(&silent)) {
        r += std::string("start FAILED: ") + dev.lastError() + "\n";
        return r;
    }
    usleep(1000 * 1000);
    r += "--- after 1 s of streaming (silence out) ---\n";
    r += dev.diagnostics();
    r += '\n';
    dev.stop();
    if (dev.lastError()[0] != '\0') r += std::string("stream error: ") + dev.lastError() + "\n";
    return r;
}

}  // namespace tt

#endif  // __ANDROID__
