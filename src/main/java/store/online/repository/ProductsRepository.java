/*
 * Disk-backed products repository using DiskHashTableLP<Integer, Product>.
 */
/**
 * ProductsRepository.java
 * 
 * Este repsoitorio gestiona los registros de productos almacenados
 * en un archivo de base de datos en disco utilizando una tabla hash.
 * Cada entrada del producto se serializa en un formato de tamaño fijo
 * y se puede crear, recuperar, actualizar, eliminar y verificar por categoria o nombres.
 * 
 * <p>Implementa todas las operaciones de CRUD (Crear, Leer, Actualizar, Eliminar)
 * y maneja la persistencia binaria de bajo nivel.
 * 
 * @author William
 */
 
package store.online.repository;

import java.io.IOException;
import java.nio.MappedByteBuffer;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Optional;

import org.springframework.stereotype.Repository;

import store.online.db.DBTableMap;
import store.online.db.DBTableMap.TableHeader;
import store.online.db.FixedSizeSerializer.FixedElementSerializer;
import store.online.db.FixedSizeSerializer.IntSerializer;
import store.online.db.FixedSizeSerializer.StringSerializer;
import store.online.db.HashFunction;
import store.online.entities.Schema;
import store.online.entities.Schema.Product;
import store.online.utils.list.ArrayList;
import store.online.utils.list.List;

/**
 * 
 * @author Alfredo
 */
@Repository
public class ProductsRepository {

	//Inicia el numero de los buckets en la tabla de hash.
	private final int INITIAL_BUCKETS = 4;

	//Esta es la ruta del archivo de la base de datos de los productos.
	private final Path PRODUCTS_DB = Paths.get("data/products.db");

	//Esto es un constructor vacio de la clase ProductsRepository.
	public ProductsRepository() {

	}

	//Aqui esta el serializador que trabaja con los valores de tipo float.
	private  static final class FloatSerializer implements FixedElementSerializer<Float>{
		@Override
		public int fixedSize(){
			return 4;
		}
		@Override
		public void write(MappedByteBuffer buf, int pos, Float v){
			buf.putFloat(pos, ( v == null ? 0.0f : v));
		}
		@Override
		public Float read(MappedByteBuffer buf, int pos){
			return buf.getFloat(pos);
		}	
	}

	//Este serializer trabaja con los objetos de tipo Product.
	private static final class ProductSerializer implements FixedElementSerializer<Schema.Product>{
		private final IntSerializer intSer = new IntSerializer();
		private final FloatSerializer floatSer = new FloatSerializer();
		private final StringSerializer nameSer = new StringSerializer(64);
		private final StringSerializer imageSer = new StringSerializer(255);
		private final StringSerializer categorySer = new StringSerializer(32);
		private final StringSerializer currencySer = new StringSerializer(8);
		@Override
		public int fixedSize(){
			return 367;
		}
		@Override
		public void write(MappedByteBuffer buf, int pos, Schema.Product p){
			if(p == null){
				p = new Schema.Product();
			}
			intSer.write(buf, pos, p.id);
			floatSer.write(buf, pos + 4, p.price);
			nameSer.write(buf, pos + 8, p.name != null ? p.name : "");
			imageSer.write(buf, pos + 72, p.image != null ? p.image : "");
			categorySer.write(buf, pos + 327, p.category != null ? p.category : "");
			currencySer.write(buf, pos + 359, p.currency != null ? p.currency : "");
		}
		@Override
		public Schema.Product read(MappedByteBuffer buf, int pos){
			Schema.Product p = new Schema.Product();
			p.id = intSer.read(buf, pos);
			p.price = floatSer.read(buf, pos + 4);
			p.name = nameSer.read(buf, pos + 8);
			p.image = imageSer.read(buf, pos + 72);
			p.category = categorySer.read(buf, pos + 327);
			p.currency = currencySer.read(buf, pos + 359);
			return p;
		}
	}

	//En este metodo se abre toda la base datos de los productos.
	private DBTableMap<Integer, Schema.Product> open() throws IOException {
		IntSerializer keySerializer = new IntSerializer();
		ProductSerializer valueSerializer = new ProductSerializer();

		DBTableMap.EntrySerializer<Integer, Schema.Product> entrySerializer = new DBTableMap.EntrySerializer<>(keySerializer, valueSerializer);

		HashFunction<Integer> hasFunc = new HashFunction<Integer>(){
			@Override
			public int hashCode(Integer key){
				return key.hashCode();
			}
		};

		return new DBTableMap<>(
			PRODUCTS_DB,
			INITIAL_BUCKETS,
			entrySerializer,
			hasFunc
		);
	}

	/**
	 * Get one product by id
	 * 
	 * @param id
	 * @return Optional<Product>
	 */
	//Aqui se obtienen los productos con su id.
	public Optional<Schema.Product> getProduct(int id) {
		try(var bdatos = open()){
			Schema.Product p = bdatos.get(id);
			return Optional.ofNullable(p);
		} catch (IOException ioe) {
			return Optional.empty();
		}
	}

		
	

	/**
	 * Return all products (simple scan via keys).
	 * 
	 * @return List<Product>
	 */
	//En este metodo se trabajan los productos de la base de datos.
	public List<Schema.Product> getProducts() {
		try(var db = open()){
			return db.getValues();
		} catch(IOException ioe){
			return new ArrayList<>(); 
		}
	}

	/**
	 * Insert new product; returns false if id already exists.
	 * 
	 * @param p
	 * @return true if inserted
	 */
	//En este metodo se insertan los productos en la base de datos.
	public boolean insertProduct(Schema.Product p) {
		try(var bdatos = open()){
			TableHeader formato = bdatos.header();
			int nuevoId = formato.serialCount();
			p.id = nuevoId;
			bdatos.put(p.id,p);
			return true;
		} catch(IOException ioe){
			return false; 
		}
	}

	/**
	 * Update existing product; returns false if product does not exist.
	 * 
	 * @param p
	 * @return true if updated
	 */
	// Aqui actualizamos cada producto en la base de datos.
	public boolean updateProduct(Schema.Product p) {
		try(var bdatos = open()){
			if(!bdatos.containsKey(p.id)){
				return false;
			}
			bdatos.put(p.id, p);
			return true;
		} catch(IOException ioe){
			return false; 
		}
	}

	/**
	 * Delete by id; returns true if something was removed.
	 * 
	 * @param id
	 * @return true if deleted
	 */
	//Para este metodo los productos se eliminan de la base de datos.
	public boolean deleteProduct(int id) {
		try (var bdatos = open()) {
			return bdatos.remove(id) != null;
		} catch (IOException ioe) {
			return false;
		}
	}

	/**
	 * Gets all the products of a given category
	 * 
	 * @param category
	 * @return List<Product>
	 */
	// Aqui el metodo realizado obtiene cada producto por categoria.
	public List<Product> getProductsByCategory(String category) {
		List<Product> prodRsp = new ArrayList<>();
		List<Product> listaProd = getProducts();
		for(Product prodAct : listaProd){
			if( prodAct != null && prodAct.category != null && prodAct.category.equals(category)){
				prodRsp.add(prodAct);
			}
		}
		return prodRsp;
	}

	/**
	 * Searches the products that have similar name
	 * 
	 * @param name
	 * @return List<Product>
	 */
	// Para este metodo cada producto se busca por su nombre.
	public List<Product> searchByName(String name) {
		List<Product> respuesta = new ArrayList<>();
		if(name == null){
			return respuesta;
		}
		String unaBusq = name.trim();
		if(unaBusq.isEmpty()){
			return respuesta;
		}
		String queryLower = unaBusq.toLowerCase();
		List<Product> prods = getProducts();
		for(Product prodAct : prods){
			if( prodAct == null || prodAct.name == null){
				continue;
			}
			String nombreArticulo = prodAct.name.toLowerCase();
			if(nombreArticulo.contains(queryLower)){
				respuesta.add(prodAct);
			}
		}
		return respuesta;
	}
}
