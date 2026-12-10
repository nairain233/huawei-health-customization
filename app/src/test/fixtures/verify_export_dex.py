"""Validate export hook definitions in a supplied 17.0.11.300 APK, without Android or native DexKit.

Usage: python app/src/test/fixtures/verify_export_dex.py /path/to/HUAWEI.apk
"""
import struct
import sys
import zipfile

BASE = 'Lcom/huawei/watchface/'
TASK = BASE + 'mvp/model/filedownload/PullTask;'
RESULT = BASE + 'mvp/model/filedownload/PullResult;'
EXPECTED = {
    (BASE + 'mvp/model/filedownload/FilePuller;', 'doUnzip', '(' + TASK + RESULT + ')V'): False,
    (BASE + 'o0;', 'a', '(Ljava/lang/String;)[B'): True,
    (TASK, 'getInstallationType', '()I'): False,
    (TASK, 'fetchOption', '()I'): False,
    (RESULT, 'fetchPathName', '()Ljava/lang/String;'): False,
    (RESULT, 'fetchStatus', '()I'): False,
    (BASE + 'l2;', 'd', '(' + BASE + 'mvp/model/datatype/TryoutBean;)V'): False,
    (BASE + 'l2;', 'b', '()V'): False,
    (BASE + 'l2;', 'a', '()V'): False,
    (BASE + 'l2;', 'a', '(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V'): False,
    (BASE + 'l2;', 'b', '(ILjava/lang/Object;)V'): False,
    (BASE + 'api/HwWatchFaceManager;', 'notifyTryOutWatchFacePaid', '(Ljava/lang/String;Ljava/lang/String;' + BASE + 'utils/callback/IBaseResponseCallback;)V'): False,
    (BASE + 'mvp/model/datatype/TryoutBean;', 'getTryOutHiTopId', '()Ljava/lang/String;'): False,
    (BASE + 'mvp/model/datatype/TryoutBean;', 'getVersion', '()Ljava/lang/String;'): False,
}


def definitions(data):
    def u4(offset):
        return struct.unpack_from('<I', data, offset)[0]

    def uleb(offset):
        value = shift = 0
        while True:
            byte = data[offset]
            offset += 1
            value |= (byte & 127) << shift
            if not byte & 128:
                return value, offset
            shift += 7

    def text(offset):
        _, start = uleb(offset)
        return data[start:data.index(b'\0', start)].decode('utf-8', errors='replace')

    strings = [text(u4(u4(60) + i * 4)) for i in range(u4(56))]
    types = [strings[u4(u4(68) + i * 4)] for i in range(u4(64))]
    protos = []
    for i in range(u4(72)):
        offset = u4(76) + i * 12
        params = u4(offset + 8)
        args = '' if not params else ''.join(types[struct.unpack_from('<H', data, params + 4 + j * 2)[0]] for j in range(u4(params)))
        protos.append('(' + args + ')' + types[u4(offset + 4)])
    methods = []
    for i in range(u4(88)):
        owner, proto, name = struct.unpack_from('<HHI', data, u4(92) + i * 8)
        methods.append((types[owner], strings[name], protos[proto]))
    for i in range(u4(96)):
        offset = u4(u4(100) + i * 32 + 24)
        if not offset:
            continue
        counts = []
        for _ in range(4):
            count, offset = uleb(offset)
            counts.append(count)
        for _ in range(counts[0] + counts[1]):
            _, offset = uleb(offset)
            _, offset = uleb(offset)
        for count in counts[2:]:
            index = 0
            for _ in range(count):
                delta, offset = uleb(offset)
                flags, offset = uleb(offset)
                code, offset = uleb(offset)
                index += delta
                yield methods[index], flags, code


def verify(apk):
    found = {}
    with zipfile.ZipFile(apk) as archive:
        for name in archive.namelist():
            if name.startswith('classes') and name.endswith('.dex'):
                data = archive.read(name)
                if b'com/huawei/watchface/mvp/model/filedownload/FilePuller;' not in data:
                    continue
                for key, flags, code in definitions(data):
                    if key in EXPECTED:
                        assert key not in found, ('duplicate definition', key)
                        assert bool(flags & 8) == EXPECTED[key], ('static mismatch', key)
                        assert code != 0, ('missing implementation', key)
                        found[key] = name
    assert found.keys() == EXPECTED.keys(), ('missing definitions', EXPECTED.keys() - found.keys())
    for key, dex in found.items():
        print('PASS', dex, ''.join(key))
    print('Verified all', len(EXPECTED), 'export and trial conversion method contracts.')


if __name__ == '__main__':
    verify(sys.argv[1])
