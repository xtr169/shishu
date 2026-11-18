"""Small read-only JVM class model reader; never resolves classes via the host JDK."""
import struct


class ClassFile:
    def __init__(self, data):
        if data[:4] != b'\xca\xfe\xba\xbe':
            raise ValueError('Not a class file')
        self.data, self.pos, self.cp = data, 8, [None]
        count = self.u2()
        while len(self.cp) < count:
            tag = self.u1()
            if tag == 1:
                value = self.take(self.u2()).decode('utf8', errors='replace')
            elif tag in (7, 8, 16, 19, 20):
                value = self.u2()
            elif tag in (9, 10, 11, 12, 17, 18):
                value = (self.u2(), self.u2())
            elif tag == 15:
                value = (self.u1(), self.u2())
            elif tag in (3, 4):
                value = self.take(4)
            elif tag in (5, 6):
                value = self.take(8)
            else:
                raise ValueError(f'Unknown constant pool tag {tag}')
            self.cp.append((tag, value))
            if tag in (5, 6):
                self.cp.append(None)
        self.flags = self.u2()
        self.name, self.parent = self.cls(self.u2()), self.cls(self.u2())
        self.interfaces = [self.cls(self.u2()) for _ in range(self.u2())]
        self.fields, self.methods = self.members(), self.members()

    def take(self, size):
        value = self.data[self.pos:self.pos + size]
        if len(value) != size:
            raise ValueError('Truncated class file')
        self.pos += size
        return value

    def u1(self):
        return self.take(1)[0]

    def u2(self):
        return struct.unpack('>H', self.take(2))[0]

    def u4(self):
        return struct.unpack('>I', self.take(4))[0]

    def utf(self, index):
        return self.cp[index][1]

    def cls(self, index):
        return self.utf(self.cp[index][1]) if index else None

    def members(self):
        result = {}
        for _ in range(self.u2()):
            flags, name, descriptor = self.u2(), self.utf(self.u2()), self.utf(self.u2())
            attributes = {}
            for _ in range(self.u2()):
                key = self.utf(self.u2())
                attributes[key] = self.take(self.u4())
            result[(name, descriptor)] = (flags, attributes)
        return result
