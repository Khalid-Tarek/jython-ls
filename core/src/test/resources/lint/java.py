# classpath: testlib
from java.util import ArrayList, NoSuchThing  # !unresolved-import
from testlib import Account
from unknownroot.pkg import Thing
import java.utl  # !unresolved-import
import java.util
import unknownroot.other

a = Account()
print a.name, a.active, a.baseMethod, Account.MAX, Account.Item
print ArrayList().nosuch  # !unknown-attribute
a.set("a")  # !no-matching-overload
a.set("a", "b")
a.set("a", 1)
a.set("a", "b", 3)
Account("x")  # !no-matching-overload
NoSuchThing()
Thing().anything()
print java, java.util, unknownroot
