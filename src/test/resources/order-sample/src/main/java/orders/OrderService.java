package orders;

class OrderService {
    Repository repo;
    String find(long id) { return repo.load(id); }
    String find(String key) { return MissingLibrary.lookup(key); }
}

interface Repository {
    String load(long id);
}
