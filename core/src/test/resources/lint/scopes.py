global gx


def f():
    return g()


def g():
    return 1


def h():
    global counter
    counter = 1


print counter


class C:
    a = 1
    b = a
    modname = __module__

    def m(self):
        return self.a


[i for i in range(3)]
print i
try:
    import json
except ImportError:
    json = None
print json
x = 1
x += 1
del x
print exit, quit, help, copyright, credits, license
print undefined_thing  # !undefined-name
