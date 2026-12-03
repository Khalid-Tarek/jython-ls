# classpath: testlib
def before():
    print total  # !used-before-assignment
    total = 0
    return total


def maybe(ok):
    if ok:
        msg = 1
    print msg  # !possibly-unbound


def both(ok):
    if ok:
        v = 1
    else:
        v = 2
    return v


def loop(items):
    n = 0
    for i in items:
        n = n + i
    return n


def carry(items):
    prev = None
    for x in items:
        if prev:
            print prev
        prev = x


def tries():
    try:
        r = int("1")
    except ValueError:
        r = 0
    return r


def forever(f):
    while True:
        line = f.readline()
        if not line:
            break
    return line


def early(ok):
    if not ok:
        return 0
    value = 1
    return value


counter = 0


def uses_global():
    global counter
    counter = counter + 1


print late
late = 1


def cleanup(mx):
    gset = None
    try:
        gset = mx.get()
        return not gset.isEmpty()
    except Exception:
        return False
    finally:
        if gset is not None:
            gset.close()
