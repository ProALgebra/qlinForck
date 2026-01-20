package poc2;

public class B {
    A create() {
        A r1 = new A(); // A1
        return r1;
    }

    A wcreate() {
        A r2 = this.create(); // c4
        return r2;
    }
}

