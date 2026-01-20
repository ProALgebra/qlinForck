package poc2;

public class Main {
    public static void main(String[] args) {
        C c1 = new C(); // C1
        C c2 = c1;
        A a1 = c1.wcreate2(); // c1
        A a2 = c2.wcreate2(); // c2
        Object o1 = new Object(); // O1
        Object o2 = new Object(); // O2
        a1.f = o1;
        a2.f = o2;
        Object v1 = a1.f;
        Object v2 = a2.f;

        if (v1 == null || v2 == null || args.length == 42) {
            System.out.println(v1);
        }
    }
}

