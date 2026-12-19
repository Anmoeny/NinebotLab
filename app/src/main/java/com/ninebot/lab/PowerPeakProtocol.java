package com.ninebot.lab;

/** F5: boot-local positive raw peak and its independent running-light rule. */
final class PowerPeakProtocol {
    static final int INDEX = 0xF5;
    static final int VERSION = 3;
    static final int SOLID = LightingProtocol.SOLID;
    static final int STROBE = LightingProtocol.STROBE;
    static final int BREATHING = LightingProtocol.BREATHING;
    static final int ALTERNATING = LightingProtocol.ALTERNATING;
    static final int RAINBOW = LightingProtocol.RAINBOW;
    static final int RAW_VALID = 1, PEAK_VALID = 2, THRESHOLD_MET = 4, SAMPLED = 8;

    private PowerPeakProtocol() { }

    static final class Settings {
        final boolean enabled;
        final int thresholdPercent, mode, red, green, blue, secondRed, secondGreen, secondBlue, strobeHz;

        Settings(boolean enabled, int thresholdPercent, int red, int green, int blue) {
            this(enabled, thresholdPercent, STROBE, red, green, blue, red, green, blue,
                    LightingProtocol.DEFAULT_STROBE_HZ);
        }

        Settings(boolean enabled, int thresholdPercent, int mode,
                int red, int green, int blue, int secondRed, int secondGreen, int secondBlue) {
            this(enabled, thresholdPercent, mode, red, green, blue, secondRed, secondGreen,
                    secondBlue, LightingProtocol.DEFAULT_STROBE_HZ);
        }

        Settings(boolean enabled, int thresholdPercent, int mode,
                int red, int green, int blue, int secondRed, int secondGreen, int secondBlue,
                int strobeHz) {
            if (thresholdPercent < 0 || thresholdPercent > 100) throw new IllegalArgumentException("阈值须为 0 到 100 的整数百分比");
            if (mode < SOLID || mode > RAINBOW) throw new IllegalArgumentException("灯效模式无效");
            if (strobeHz < LightingProtocol.MIN_STROBE_HZ || strobeHz > LightingProtocol.MAX_STROBE_HZ) {
                throw new IllegalArgumentException("爆闪频率须为 1 到 10 Hz");
            }
            if ((red | green | blue | secondRed | secondGreen | secondBlue) < 0
                    || red > 255 || green > 255 || blue > 255
                    || secondRed > 255 || secondGreen > 255 || secondBlue > 255) {
                throw new IllegalArgumentException("颜色须为 0 到 255");
            }
            this.enabled=enabled;this.thresholdPercent=thresholdPercent;this.mode=mode;
            this.red=red;this.green=green;this.blue=blue;
            this.secondRed=secondRed;this.secondGreen=secondGreen;this.secondBlue=secondBlue;
            this.strobeHz=strobeHz;
        }

        int rgb() { return 0xFF000000 | red << 16 | green << 8 | blue; }
        int secondRgb() { return 0xFF000000 | secondRed << 16 | secondGreen << 8 | secondBlue; }
        Settings withEnabled(boolean enabled) { return new Settings(enabled, thresholdPercent, mode, red, green, blue, secondRed, secondGreen, secondBlue, strobeHz); }
        boolean sameSetting(Settings other) { return other != null && enabled==other.enabled && thresholdPercent==other.thresholdPercent
                && mode==other.mode && red==other.red && green==other.green && blue==other.blue
                && secondRed==other.secondRed && secondGreen==other.secondGreen && secondBlue==other.secondBlue
                && strobeHz==other.strobeHz; }
    }

    static final class Snapshot {
        final Settings settings;
        final int flags, raw, peak, percent;
        final long tick;
        Snapshot(Settings settings, int flags, int raw, int peak, int percent, long tick) {
            this.settings=settings;this.flags=flags;this.raw=raw;this.peak=peak;this.percent=percent;this.tick=tick;
        }
        boolean rawValid() { return (flags & RAW_VALID) != 0; }
        boolean peakValid() { return (flags & PEAK_VALID) != 0; }
        boolean sampled() { return (flags & SAMPLED) != 0; }
        boolean thresholdMet() { return (flags & THRESHOLD_MET) != 0; }
        boolean percentValid() { return rawValid() && peakValid() && raw >= 0; }
        String rawText() { return rawValid() ? Integer.toString(raw) : "不可用"; }
        String peakText() { return peakValid() ? Integer.toString(peak) : "尚未学到正值"; }
        String percentText() { return percentValid() ? percent + "%" : "—"; }
    }

    static Settings defaults() { return new Settings(false,50,STROBE,255,105,180,0,215,255,LightingProtocol.DEFAULT_STROBE_HZ); }
    static int alternatingSecondColor() { return 0xFF00D7FF; }
    static byte[] readRequest() { return frame(new byte[0]); }
    static byte[] clearPeakRequest() { return frame(new byte[8]); }
    static byte[] setRequest(Settings value) {
        if (value==null) throw new IllegalArgumentException("功率爆闪设置不能为空");
        return frame(new byte[]{VERSION,(byte)(value.enabled?1:0),(byte)value.thresholdPercent,
                (byte)LightingProtocol.packMode(value.mode, value.strobeHz),
                (byte)value.red,(byte)value.green,(byte)value.blue,(byte)value.secondRed,
                (byte)value.secondGreen,(byte)value.secondBlue,(byte)0xA5});
    }
    private static byte[] frame(byte[] payload) {
        byte[] frame=new byte[7+payload.length];
        frame[0]=0x5A;frame[1]=(byte)0xA5;frame[2]=(byte)payload.length;frame[3]=0x3E;frame[4]=1;frame[5]=0x70;frame[6]=(byte)INDEX;
        System.arraycopy(payload,0,frame,7,payload.length);return frame;
    }

    static boolean isReply(byte[] frame) {
        if(frame==null || frame.length!=28 || (frame[0]&255)!=0x5A || (frame[1]&255)!=0xA5 || (frame[2]&255)!=21
                || (frame[3]&255)!=1 || (frame[4]&255)!=0x3E || (frame[5]&255)!=0x71 || (frame[6]&255)!=INDEX
                || frame[7]!=VERSION || (frame[8]&255)>1 || (frame[9]&255)>100
                || !LightingProtocol.isPackedModeValid(frame[10]&255)
                || (frame[17]&~15)!=0 || (frame[22]&255)>100 || (frame[27]&255)!=0xA5) return false;
        int flags=frame[17]&255,raw=signed16(frame,18),peak=unsigned16(frame,20),percent=frame[22]&255;
        if (((flags&PEAK_VALID)!=0)!=(peak>0) || peak>32767) return false;
        if ((flags&SAMPLED)==0 && (flags!=0 || raw!=0 || peak!=0 || percent!=0 || uint32(frame,23)!=0)) return false;
        if ((flags&RAW_VALID)==0 && raw!=0) return false;
        if ((flags&RAW_VALID)!=0 && raw>peak) return false;
        int expected=(flags&RAW_VALID)!=0 && raw>0 && peak>0 ? raw*100/peak : 0;
        if(percent!=expected) return false;
        boolean met=frame[8]==1 && (flags&RAW_VALID)!=0 && raw>0 && peak>0 && raw*100>(frame[9]&255)*peak;
        return ((flags&THRESHOLD_MET)!=0)==met;
    }

    static Snapshot parseReply(byte[] frame) {
        if(!isReply(frame)) throw new IllegalArgumentException("F5 功率峰值回执格式无效");
        int packedMode=frame[10]&255;
        return new Snapshot(new Settings(frame[8]==1,frame[9]&255,LightingProtocol.unpackMode(packedMode),
                frame[11]&255,frame[12]&255,frame[13]&255,frame[14]&255,
                frame[15]&255,frame[16]&255,LightingProtocol.unpackStrobeHz(packedMode)), frame[17]&255,signed16(frame,18),
                unsigned16(frame,20),frame[22]&255,uint32(frame,23));
    }
    private static int unsigned16(byte[] value,int offset) { return (value[offset]&255)|((value[offset+1]&255)<<8); }
    private static int signed16(byte[] value,int offset) { return (short)unsigned16(value,offset); }
    private static long uint32(byte[] value,int offset) { return (value[offset]&255L)|((value[offset+1]&255L)<<8)|((value[offset+2]&255L)<<16)|((value[offset+3]&255L)<<24); }
}
