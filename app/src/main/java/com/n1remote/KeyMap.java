package com.n1remote;

/**
 * 字符 → Android 键码映射。
 * <p>
 * 盒子的 {@code /v1/keyevent} 只接受一个 keycode，无法携带 shift 状态，
 * 所以只能发"未按下 shift 时"的字符：小写字母、数字、以及不需要 shift 的符号。
 * 大写字母按小写键码发送（电视搜索基本不区分大小写）。
 */
class KeyMap {

    /** 无法映射时返回 -1 */
    static int codeOf(char c) {
        if (c >= 'a' && c <= 'z') {
            return 29 + (c - 'a');          // KEYCODE_A = 29 … KEYCODE_Z = 54
        }
        if (c >= 'A' && c <= 'Z') {
            return 29 + (c - 'A');
        }
        if (c >= '0' && c <= '9') {
            return 7 + (c - '0');           // KEYCODE_0 = 7 … KEYCODE_9 = 16
        }
        switch (c) {
            case ' ':
                return 62;                  // SPACE
            case '\n':
            case '\r':
                return 66;                  // ENTER
            case '\t':
                return 61;                  // TAB
            case ',':
                return 55;
            case '.':
                return 56;
            case '-':
                return 69;
            case '=':
                return 70;
            case '[':
                return 71;
            case ']':
                return 72;
            case '\\':
                return 73;
            case ';':
                return 74;
            case '\'':
                return 75;
            case '/':
                return 76;
            case '@':
                return 77;
            case '+':
                return 81;
            case '*':
                return 17;
            case '#':
                return 18;
            default:
                // 中文、全角标点、需要 shift 的符号（? ! ( ) % & " < > _ 等）都无法表达
                return -1;
        }
    }
}
